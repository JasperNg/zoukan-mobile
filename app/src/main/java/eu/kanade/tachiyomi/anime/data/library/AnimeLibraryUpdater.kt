package eu.kanade.tachiyomi.anime.data.library

import eu.kanade.domain.anime.interactor.SyncEpisodesWithSource
import eu.kanade.domain.anime.interactor.SyncSeasonsWithSource
import eu.kanade.domain.anime.interactor.UpdateAnime
import eu.kanade.domain.anime.model.toSAnime
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadManager
import eu.kanade.tachiyomi.anime.data.download.AnimeTorrentResolver
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import exh.source.MERGED_SOURCE_ID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import logcat.LogPriority
import mihon.anime.domain.chapter.interactor.FilterChaptersForDownload
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.library.model.LibraryManga
import tachiyomi.anime.domain.library.service.LibraryPreferences
import tachiyomi.anime.domain.libraryUpdateError.model.LibraryUpdateError
import tachiyomi.anime.domain.libraryUpdateError.repository.LibraryUpdateErrorRepository
import tachiyomi.anime.domain.libraryUpdateErrorMessage.model.LibraryUpdateErrorMessage
import tachiyomi.anime.domain.libraryUpdateErrorMessage.repository.LibraryUpdateErrorMessageRepository
import tachiyomi.anime.domain.manga.interactor.FetchInterval
import tachiyomi.anime.domain.manga.repository.MangaMergeRepository
import tachiyomi.anime.domain.manga.repository.MangaRepository
import tachiyomi.core.common.util.system.logcat
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class AnimeLibraryUpdater(
    private val preferences: LibraryPreferences,
    private val sources: AnimeSourceManager,
    private val repository: MangaRepository,
    private val merges: MangaMergeRepository,
    private val fetchInterval: FetchInterval,
    private val updateAnime: UpdateAnime,
    private val episodes: SyncEpisodesWithSource,
    private val seasons: SyncSeasonsWithSource,
    private val filterDownloads: FilterChaptersForDownload,
    private val errors: LibraryUpdateErrorRepository,
    private val messages: LibraryUpdateErrorMessageRepository,
    private val torrents: AnimeTorrentResolver,
    private val downloads: () -> AnimeDownloadManager,
) {
    private val updateLock = Mutex()

    data class Report(val updates: Map<String, Int>, val failures: Int)

    private data class Entry(val anime: Anime, val owner: Anime = anime, val download: Boolean = true)

    suspend fun update(
        maxSources: Int,
        categoryId: Long = -1,
        animeIds: Set<Long> = emptySet(),
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Report = updateLock.withLock {
        val window = fetchInterval.getWindow(ZonedDateTime.now())
        val policy = AnimeLibraryUpdatePolicy(
            preferences.updateCategories().get(),
            preferences.updateCategoriesExclude().get(),
            preferences.autoUpdateMangaRestrictions().get(),
            window.second,
        )
        val targets = repository.getLibraryManga().filter {
            if (animeIds.isNotEmpty()) it.id in animeIds else policy.include(it, categoryId)
        }.flatMap { expand(it.manga) }.distinctBy { it.anime.id }
        sources.isInitialized.first { it }
        val completed = AtomicInteger()
        val failures = AtomicInteger()
        val queued = AtomicBoolean()
        val semaphore = Semaphore(maxSources)
        onProgress(0, targets.size)
        val updates = coroutineScope {
            targets.groupBy { it.anime.source }.values.map { group ->
                async {
                    semaphore.withPermit {
                        val found = mutableListOf<Pair<String, Int>>()
                        for (entry in group) {
                            currentCoroutineContext().ensureActive()
                            try {
                                val count = updateEntry(entry, window, queued)
                                errors.deleteMangaError(listOf(entry.anime.id))
                                if (count > 0) found += entry.owner.title to count
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                if (e is VirtualMachineError || e is ThreadDeath) throw e
                                failures.incrementAndGet()
                                logcat(LogPriority.ERROR, e) { "Anime update failed (${entry.anime.id})" }
                                val message = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                                val id = messages.insert(LibraryUpdateErrorMessage(-1, message))
                                errors.upsert(LibraryUpdateError(-1, entry.anime.id, id))
                            }
                            onProgress(completed.incrementAndGet(), targets.size)
                        }
                        found
                    }
                }
            }.awaitAll().flatten()
        }
        if (queued.get()) downloads().startDownloads()
        preferences.lastUpdatedTimestamp().set(System.currentTimeMillis())
        if (updates.isNotEmpty()) {
            val badge = preferences.newUpdatesCount()
            badge.set(badge.get() + updates.sumOf { it.second })
        }
        Report(updates.groupingBy { it.first }.fold(0) { sum, item -> sum + item.second }, failures.get())
    }

    private suspend fun expand(anime: Anime): List<Entry> {
        if (anime.source != MERGED_SOURCE_ID) return listOf(Entry(anime))
        return merges.getReferencesById(anime.id).mapNotNull { reference ->
            if (!reference.getChapterUpdates || reference.animeSourceId == MERGED_SOURCE_ID) return@mapNotNull null
            val child = repository.getMangaByUrlAndSourceId(reference.animeUrl, reference.animeSourceId)
                ?: return@mapNotNull null
            Entry(child, anime, reference.downloadEpisodes)
        }
    }

    private suspend fun updateEntry(entry: Entry, window: Pair<Long, Long>, queued: AtomicBoolean): Int {
        val anime = entry.anime
        val source = sources.getOrStub(anime.source)
        torrents.prepareSource(source.id)
        if (preferences.autoUpdateMetadata().get()) {
            val metadata = source.getAnimeDetails(anime.toSAnime())
            check(updateAnime.awaitUpdateFromSource(anime, metadata, preferences.updateMangaTitles().get()))
        }

        suspend fun refreshEpisodes(title: Anime): Int {
            val items = source.getEpisodeList(title.toSAnime())
            // A long-running fetch may outlive a library removal.
            val owner = repository.getMangaById(entry.owner.id)
            if (!owner.favorite) return 0
            val current = if (title.id == entry.owner.id) owner else repository.getMangaById(title.id)
            val added = episodes.await(items, current, source, fetchWindow = window)
            if (entry.download && added.isNotEmpty()) {
                val selected = filterDownloads.await(entry.owner, added)
                if (selected.isNotEmpty() && downloads().enqueue(current, selected, autoStart = false)) {
                    queued.set(true)
                }
            }
            return added.size
        }

        return when (anime.fetchType) {
            FetchType.Episodes -> refreshEpisodes(anime)
            FetchType.Seasons -> {
                val items = source.getSeasonList(anime.toSAnime())
                if (!repository.getMangaById(entry.owner.id).favorite) return 0
                val children = seasons.await(items, anime, source, fetchWindow = window)
                if (!preferences.updateSeasonOnLibraryUpdate().get()) return 0
                children.filter { !it.favorite && it.fetchType == FetchType.Episodes }.sumOf { refreshEpisodes(it) }
            }
        }
    }
}

internal class AnimeLibraryUpdatePolicy(
    private val included: Set<String>,
    private val excluded: Set<String>,
    private val restrictions: Set<String>,
    private val latest: Long,
) {
    fun include(entry: LibraryManga, category: Long): Boolean {
        val categories = entry.categories.ifEmpty { listOf(0L) }
        if (category != -1L) {
            if (category !in categories) return false
        } else {
            if (categories.any { it.toString() in excluded }) return false
            if (included.isNotEmpty() && categories.none { it.toString() in included }) return false
        }
        val anime = entry.manga
        return when {
            anime.updateStrategy == UpdateStrategy.ONLY_FETCH_ONCE && entry.totalChapters > 0 -> false
            LibraryPreferences.ANIME_NON_COMPLETED in restrictions && anime.status.toInt() == SAnime.COMPLETED -> false
            LibraryPreferences.ANIME_HAS_UNSEEN in restrictions && entry.unreadCount != 0L -> false
            LibraryPreferences.ANIME_NON_SEEN in restrictions && entry.totalChapters > 0L && !entry.hasStarted -> false
            LibraryPreferences.ANIME_OUTSIDE_RELEASE_PERIOD in restrictions && anime.nextUpdate > latest -> false
            else -> true
        }
    }
}
