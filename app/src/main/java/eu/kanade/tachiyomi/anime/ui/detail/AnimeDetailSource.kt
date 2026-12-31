package eu.kanade.tachiyomi.anime.ui.detail

import eu.kanade.domain.anime.interactor.SyncEpisodesWithSource
import eu.kanade.domain.anime.interactor.SyncSeasonsWithSource
import eu.kanade.domain.anime.interactor.UpdateAnime
import eu.kanade.domain.anime.model.toSAnime
import eu.kanade.tachiyomi.anime.data.download.AnimeTorrentResolver
import eu.kanade.tachiyomi.anime.preferences.AnimeLibraryPreferences
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.util.system.toWebViewHeaders
import exh.source.MERGED_SOURCE_ID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import logcat.LogPriority
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tachiyomi.anime.domain.anime.interactor.GetAnime
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.chapter.interactor.GetMergedChaptersByMangaId
import tachiyomi.anime.domain.chapter.repository.ChapterRepository
import tachiyomi.anime.domain.manga.interactor.FetchInterval
import tachiyomi.anime.domain.manga.interactor.GetMangaWithChaptersAndSeasons
import tachiyomi.anime.domain.manga.interactor.GetMergedMangaById
import tachiyomi.anime.domain.manga.interactor.GetMergedReferencesById
import tachiyomi.anime.domain.manga.repository.MangaRepository
import tachiyomi.anime.domain.season.interactor.GetAnimeSeasonsByParentId
import tachiyomi.anime.domain.season.service.getSeasonSortComparator
import tachiyomi.anime.domain.season.service.seasonSortAlphabetically
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.time.ZonedDateTime

internal fun AnimeSourceManager.webViewHeaders(sourceId: Long): Map<String, String> =
    (get(sourceId) as? AnimeHttpSource)?.headers?.toWebViewHeaders().orEmpty()

internal class AnimeDetailSource(
    val sources: AnimeSourceManager = Injekt.get(),
    private val getAnime: GetAnime = Injekt.get(),
    private val mangaRepository: MangaRepository = Injekt.get(),
    private val chapterRepository: ChapterRepository = Injekt.get(),
    private val getSeasons: GetAnimeSeasonsByParentId = Injekt.get(),
    private val mergedAnime: GetMergedMangaById = Injekt.get(),
    private val mergedReferences: GetMergedReferencesById = Injekt.get(),
    private val mergedEpisodes: GetMergedChaptersByMangaId = Injekt.get(),
    private val updateAnime: UpdateAnime = Injekt.get(),
    private val syncEpisodes: SyncEpisodesWithSource = Injekt.get(),
    private val syncSeasons: SyncSeasonsWithSource = Injekt.get(),
    private val preferences: AnimeLibraryPreferences = Injekt.get(),
    private val fetchInterval: FetchInterval = Injekt.get(),
    private val torrents: AnimeTorrentResolver = Injekt.get(),
) {
    suspend fun observe(initial: Anime, titles: Flow<Anime>): Flow<AnimeDetailData> {
        val id = initial.id
        if (initial.source == MERGED_SOURCE_ID) {
            return combine(
                titles,
                mergedEpisodes.subscribe(id),
                mergedAnime.subscribe(id),
                mergedReferences.subscribe(id),
            ) { anime, episodes, children, references ->
                AnimeDetailData(anime, episodes, emptyList(), children.associateBy { it.id }, references)
            }
        }
        // The interactor owns fetch-type switches. Reuse the live title that already supplied the header.
        val repository = object : MangaRepository by mangaRepository {
            override suspend fun getMangaByIdAsFlow(id: Long) = titles
        }
        return GetMangaWithChaptersAndSeasons(repository, chapterRepository).subscribe(id).map { (anime, episodes, seasons) ->
            val comparator = getSeasonSortComparator(anime)
                .let { if (anime.seasonSortDescending()) it.reversed() else it }
                .thenComparator(seasonSortAlphabetically)
            AnimeDetailData(anime, episodes, seasons.sortedWith(comparator))
        }
    }

    fun url(anime: Anime): String? {
        val source = sources.get(anime.source) as? AnimeHttpSource
        val remote = try {
            source?.getAnimeUrl(anime.toSAnime())
        } catch (e: Throwable) {
            e.rethrowIfFatal()
            // Extensions may not implement a public URL. Keep the rest of the detail screen usable.
            logcat(LogPriority.WARN, e)
            null
        }
        return (remote ?: anime.url).toHttpUrlOrNull()?.toString()
    }

    suspend fun refresh(data: AnimeDetailData, manual: Boolean) {
        if (!data.isMerged) {
            fetch(data.anime, manual)
            return
        }
        // Continue refreshing other sources when a single extension fails.
        var failure: Throwable? = null
        for (reference in data.references) {
            if (reference.animeSourceId == MERGED_SOURCE_ID) continue
            val child = data.children[reference.animeId] ?: continue
            if (!reference.getChapterUpdates && !reference.isInfoManga) continue
            try {
                val current = fetch(child, manual, reference.getChapterUpdates)
                if (reference.isInfoManga) {
                    check(updateAnime.awaitUpdateFromSource(data.anime, current.toSAnime(), updateTitle = true))
                }
            } catch (e: Throwable) {
                e.rethrowIfFatal()
                failure = e
            }
        }
        failure?.let { throw it }
    }

    suspend fun fetch(anime: Anime, manual: Boolean, fetchList: Boolean = true): Anime {
        sources.isInitialized.first { it }
        val source = sources.getOrStub(anime.source)
        torrents.prepareSource(source.id)
        val details = source.getAnimeDetails(anime.toSAnime())
        check(updateAnime.awaitUpdateFromSource(anime, details, preferences.updateMangaTitles().get()))
        val current = requireNotNull(getAnime.await(anime.id))
        if (!fetchList) return current
        val window = fetchInterval.getWindow(ZonedDateTime.now())
        suspend fun episodes(title: Anime) {
            val items = source.getEpisodeList(title.toSAnime())
            syncEpisodes.await(items, title, source, manualFetch = manual, fetchWindow = window)
        }

        when (current.fetchType) {
            FetchType.Episodes -> episodes(current)
            FetchType.Seasons -> {
                val seasons = source.getSeasonList(current.toSAnime())
                syncSeasons.await(seasons, current, source, manualFetch = manual, fetchWindow = window)
                if (preferences.updateSeasonOnRefresh().get()) {
                    getSeasons.await(current.id).filter { it.anime.fetchType == FetchType.Episodes }
                        .forEach { episodes(it.anime) }
                }
            }
        }
        return current
    }
}
