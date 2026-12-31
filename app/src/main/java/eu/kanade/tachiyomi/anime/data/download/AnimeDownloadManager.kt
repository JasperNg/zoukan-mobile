package eu.kanade.tachiyomi.anime.data.download

import android.content.Context
import eu.kanade.tachiyomi.anime.data.download.model.AnimeDownload
import eu.kanade.tachiyomi.anime.data.download.model.AnimeDownload.State
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.data.download.index.IndexReadiness
import eu.kanade.tachiyomi.data.download.index.OpenLookupResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.category.interactor.GetCategories
import tachiyomi.anime.domain.download.service.DownloadPreferences
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.core.common.util.system.MemoryTier
import tachiyomi.core.common.util.system.logcat
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import tachiyomi.source.local.entries.anime.isLocal
import tachiyomi.source.local.io.anime.LocalAnimeSourceFileSystem
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

private typealias QueueEdit = (List<AnimeDownload>) -> List<AnimeDownload>

class AnimeDownloadManager(
    private val context: Context,
    private val provider: AnimeDownloadProvider,
    private val cache: AnimeDownloadCache,
    private val store: AnimeDownloadStore,
    private val downloader: AnimeDownloader,
    private val sources: AnimeSourceManager,
    private val preferences: DownloadPreferences,
    private val categories: GetCategories,
    private val local: LocalAnimeSourceFileSystem,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    val state get() = cache.state
    val changes get() = cache.changes

    private val queue = MutableStateFlow<List<AnimeDownload>>(emptyList())
    val queueState = queue.asStateFlow()
    private val running = MutableStateFlow(false)
    val isDownloaderRunning = running.asStateFlow()
    val isRunning get() = running.value
    private val worker = Mutex()
    private val active = ConcurrentHashMap<Long, Job>()
    private val restoration = Mutex()

    // UI edits can arrive before the database and installed sources are ready. Replay them in order
    // on the saved queue instead of persisting a partial list. Null means restoration has finished.
    private var initialEdits: MutableList<QueueEdit>? = mutableListOf()

    init {
        launchAction { restoreQueue() }
    }

    private fun launchAction(block: suspend () -> Unit) = scope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Could not update the anime download queue" }
        }
    }

    private suspend fun restoreQueue() = restoration.withLock {
        if (synchronized(queue) { initialEdits == null }) return@withLock
        val saved = store.restore()
        synchronized(queue) {
            val edits = initialEdits ?: return@withLock
            val current = edits.fold(saved) { entries, apply -> apply(entries) }
            if (edits.isNotEmpty()) store.save(current)
            initialEdits = null
            queue.value = current
        }
    }

    /** Set [alt] to use FFmpeg for progressive HTTP videos that the direct transfer cannot handle. */
    fun downloadEpisodes(
        anime: Anime,
        episodes: List<Episode>,
        autoStart: Boolean = true,
        alt: Boolean = false,
        video: Video? = null,
    ) = launchAction { enqueue(anime, episodes, autoStart, alt, video) }

    suspend fun enqueue(
        anime: Anime,
        episodes: List<Episode>,
        autoStart: Boolean = true,
        alt: Boolean = false,
        video: Video? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        if (episodes.isEmpty() || anime.source == LocalAnimeSource.ID) return@withContext false
        restoreQueue()
        sources.isInitialized.first { it }
        val source = sources.get(anime.source) as? AnimeHttpSource ?: return@withContext false
        val allowFiller = preferences.downloadFillermarkedEpisodes().get()
        val additions = episodes
            .filter { it.animeId == anime.id && (allowFiller || !it.fillermark) }
            .filterNot {
                isEpisodeDownloaded(it.name, it.scanlator, anime.ogTitle, anime.source) &&
                    openVideo(source, anime, it) !is OpenLookupResult.ConfirmedMissing
            }
            .sortedByDescending { it.sourceOrder }
            .map { AnimeDownload(source, anime, it, alt, video).apply { status = State.QUEUE } }
        if (additions.isEmpty()) return@withContext false
        val added = mutate { (it + additions).distinctBy { download -> download.episode.id } }
        if (autoStart) startDownloads()
        added
    }

    private fun mutate(block: QueueEdit) = synchronized(queue) {
        val changed = block(queue.value)
        if (initialEdits == null && changed == queue.value) return@synchronized false
        initialEdits?.add(block) ?: store.save(changed)
        queue.value = changed
        true
    }

    fun getQueuedDownloadOrNull(episodeId: Long) = queue.value.find { it.episode.id == episodeId }

    fun startDownloads() {
        if (!isRunning) AnimeDownloadJob.start(context, preferences.downloadOnlyOverWifi().get())
    }

    fun pauseDownloads() = AnimeDownloadJob.stop(context)

    fun clearQueue() {
        synchronized(queue) {
            initialEdits = null
            queue.value = emptyList()
            store.clear()
        }
        active.values.forEach { it.cancel() }
        pauseDownloads()
    }

    fun startDownloadNow(episodeId: Long) = launchAction {
        restoreQueue()
        val download = getQueuedDownloadOrNull(episodeId) ?: AnimeDownload.fromEpisodeId(episodeId) ?: return@launchAction
        addDownloadsToStartOfQueue(listOf(download))
    }

    fun addDownloadsToStartOfQueue(downloads: List<AnimeDownload>) {
        val allowFiller = preferences.downloadFillermarkedEpisodes().get()
        val priority = downloads.filter { allowFiller || !it.episode.fillermark || getQueuedDownloadOrNull(it.episode.id) != null }
        if (priority.isEmpty()) return
        priority.filter { it.status != State.DOWNLOADING }.forEach { it.status = State.QUEUE }
        mutate { current ->
            val inFlight = current.filter { it.status == State.DOWNLOADING }.associateBy { it.episode.id }
            (priority.map { inFlight[it.episode.id] ?: it } + current).distinctBy { it.episode.id }
        }
        startDownloads()
    }

    fun reorderQueue(downloads: List<AnimeDownload>) {
        val order = downloads.mapIndexed { index, entry -> entry.episode.id to index }.toMap()
        mutate { entries -> entries.sortedBy { order[it.episode.id] ?: Int.MAX_VALUE } }
    }

    /** One transfer per source. The app-wide RAM tier also caps the user's parallel-source preference. */
    internal suspend fun runQueue(onProgress: (Int, Int) -> Unit): Int = worker.withLock {
        restoreQueue()
        val limit = preferences.parallelSourceLimit().get()
            .coerceIn(1, MemoryTier.maxConcurrentLibraryUpdateSources(context))
        var processed = 0
        var errors = 0
        running.value = true
        try {
            queue.value.filter { it.status == State.ERROR }.forEach { it.status = State.QUEUE }
            while (true) {
                val batch = synchronized(queue) {
                    queue.value.asSequence().filter { it.status == State.QUEUE }
                        .distinctBy { it.source.id }.take(limit).toList()
                        .also { if (it.isEmpty()) running.value = false }
                }
                if (batch.isEmpty()) break
                onProgress(processed, processed + queue.value.count { it.status == State.QUEUE })
                coroutineScope { batch.map { launch(Dispatchers.IO) { transfer(it) } }.joinAll() }
                processed += batch.size
                errors += batch.count { it.status == State.ERROR }
            }
            errors
        } finally {
            running.value = false
        }
    }

    private suspend fun transfer(download: AnimeDownload) {
        val id = download.episode.id
        active[id] = currentCoroutineContext().job
        try {
            if (queue.value.none { it === download }) return
            download.status = State.DOWNLOADING
            downloader.download(download)
            download.status = State.DOWNLOADED
            mutate { entries -> entries.filterNot { it === download } }
        } catch (e: CancellationException) {
            download.status = if (queue.value.any { it === download }) State.QUEUE else State.NOT_DOWNLOADED
            throw e
        } catch (e: Throwable) {
            if (e is VirtualMachineError || e is ThreadDeath) throw e
            download.status = State.ERROR
            logcat(LogPriority.ERROR, e) { "Anime episode download failed ($id)" }
        } finally {
            active.remove(id)
        }
    }

    fun cancelQueuedDownloads(downloads: List<AnimeDownload>) {
        if (downloads.isEmpty()) return
        val ids = downloads.mapTo(hashSetOf()) { it.episode.id }
        mutate { entries -> entries.filterNot { it.episode.id in ids } }
        for (id in ids) active[id]?.cancel()
    }

    /** Probe exactly one episode on IO and retain its URI for playback. */
    internal suspend fun openVideo(source: AnimeSource, anime: Anime, episode: Episode): OpenLookupResult<Video>? =
        withContext(Dispatchers.IO) {
            if (episode.animeId != anime.id) return@withContext null
            if (source.isLocal()) return@withContext OpenLookupResult.Found(buildVideo(source, anime, episode))
            val snapshot = state.value
            val (sourceDir, animeDir) = cache.path(snapshot.index, anime)
            val names = provider.getValidEpisodeDirNames(episode.name, episode.scanlator)
            val leaf = snapshot.index.findLeaf(sourceDir, animeDir, names)
            if (leaf == null && snapshot.readiness == IndexReadiness.READY) return@withContext null
            when (val result = provider.openEpisode(snapshot, sourceDir, animeDir, names, leaf)) {
                is OpenLookupResult.Found -> {
                    if (state.value.rootGeneration != snapshot.rootGeneration) return@withContext null
                    OpenLookupResult.Found(video(result.handle, episode))
                }
                is OpenLookupResult.ConfirmedMissing -> {
                    cache.evictMissingEpisode(result.rootGeneration, result.revision, result.sourceDir, result.titleDir, result.leaf.name)
                    result
                }
                is OpenLookupResult.Unavailable -> result
            }
        }

    private fun video(uri: String, episode: Episode) =
        Video(videoUrl = uri, videoTitle = episode.name, initialized = true).apply { status = Video.State.Ready }

    fun buildVideo(source: AnimeSource, anime: Anime, episode: Episode): Video {
        val file = if (source.isLocal()) {
            local.getEpisodeFile(episode.url)
        } else {
            provider.findEpisodeDir(episode.name, episode.scanlator, anime.ogTitle, source)?.videoFile()
        } ?: throw IOException("Downloaded anime video is unavailable")
        return video(file.uri.toString(), episode)
    }

    fun isEpisodeDownloaded(
        episodeName: String,
        episodeScanlator: String?,
        animeTitle: String,
        sourceId: Long,
        skipCache: Boolean = false,
    ) = cache.isEpisodeDownloaded(episodeName, episodeScanlator, animeTitle, sourceId, skipCache)

    fun getDownloadCount() = cache.getTotalDownloadCount()

    fun getDownloadCount(anime: Anime) = cache.getDownloadCount(anime)

    fun getDownloadedEpisodes(anime: Anime) = cache.getDownloadedEpisodes(anime)

    fun getTotalDownloadCount() = cache.getTotalDownloadCount()

    fun getTotalDownloadSize() = cache.getTotalDownloadSize()

    fun getDownloadSize() = cache.getDownloadSize()

    fun getDownloadSize(anime: Anime) = cache.getDownloadSize(anime)

    fun deleteEpisodes(episodes: List<Episode>, anime: Anime, source: AnimeSource) = launchAction {
        removeEpisodes(episodes, anime, source)
    }

    suspend fun removeEpisodes(episodes: List<Episode>, anime: Anime) {
        sources.isInitialized.first { it }
        removeEpisodes(episodes, anime, sources.getOrStub(anime.source))
    }

    suspend fun removeEpisodes(episodes: List<Episode>, anime: Anime, source: AnimeSource) =
        withContext(Dispatchers.IO) {
            if (source.isLocal()) return@withContext
            restoreQueue()
            val exclude = preferences.removeExcludeCategories().get()
            val protected = exclude.isNotEmpty() &&
                categories.await(anime.id).map { it.id }.ifEmpty { listOf(0L) }.any { it.toString() in exclude }
            val removeBookmarks = preferences.removeBookmarkedChapters().get()
            val selected = episodes.filter {
                it.animeId == anime.id && (!protected || !it.seen) && (removeBookmarks || !it.bookmark)
            }
            cancelQueuedDownloads(selected.mapNotNull { getQueuedDownloadOrNull(it.id) })
            if (selected.isEmpty()) return@withContext
            provider.mutationLock(source).withLock {
                val generation = state.value.rootGeneration
                val (_, files) = provider.findEpisodeDirs(selected, anime, source)
                val removed = mutableSetOf<String>()
                try {
                    for (file in files) {
                        val name = file.name ?: continue
                        if (file.isDirectory && file.delete()) removed += name
                    }
                } finally {
                    // Never remove a parent based on cached absence or a potentially partial provider listing.
                    if (removed.isNotEmpty()) {
                        withContext(NonCancellable) {
                            cache.removeEpisodes(provider.getSourceDirName(source), provider.getAnimeDirName(anime.ogTitle), removed, generation)
                        }
                    }
                }
            }
        }

    fun deleteAnime(anime: Anime, source: AnimeSource, removeQueued: Boolean = true) = launchAction {
        removeAnime(anime, source, removeQueued)
    }

    suspend fun removeAnime(anime: Anime, source: AnimeSource, removeQueued: Boolean = true) = withContext(Dispatchers.IO) {
        if (source.isLocal()) return@withContext
        restoreQueue()
        if (removeQueued) cancelQueuedDownloads(queue.value.filter { it.anime.id == anime.id })
        provider.mutationLock(source).withLock {
            val generation = state.value.rootGeneration
            val directory = provider.findAnimeDir(anime.ogTitle, source) ?: return@withContext
            if (directory.isDirectory && directory.delete()) {
                withContext(NonCancellable) {
                    cache.removeAnime(provider.getSourceDirName(source), provider.getAnimeDirName(anime.ogTitle), generation)
                }
            }
        }
    }

    fun renameSource(oldSource: AnimeSource, newSource: AnimeSource) {
        launchAction {
            val old = provider.getSourceDirName(oldSource)
            val new = provider.getSourceDirName(newSource)
            provider.mutationLock(oldSource).withLock {
                val generation = state.value.rootGeneration
                if (old != new && provider.renameSource(oldSource, newSource)) {
                    withContext(NonCancellable) {
                        cache.renameSource(old, new, generation)
                    }
                }
            }
        }
    }

    suspend fun renameAnime(anime: Anime, newTitle: String) = withContext(Dispatchers.IO) {
        if (anime.source == LocalAnimeSource.ID) return@withContext
        val old = provider.getAnimeDirName(anime.ogTitle)
        val new = provider.getAnimeDirName(newTitle)
        if (old == new) return@withContext
        val source = sources.getOrStub(anime.source)
        provider.mutationLock(source).withLock {
            val generation = state.value.rootGeneration
            if (provider.renameAnime(source, anime, newTitle)) {
                withContext(NonCancellable) {
                    cache.renameAnime(provider.getSourceDirName(source), old, new, anime.id, generation)
                }
            }
        }
    }

    suspend fun renameEpisode(source: AnimeSource, anime: Anime, oldEpisode: Episode, newEpisode: Episode) =
        withContext(Dispatchers.IO) {
            if (source.isLocal()) return@withContext
            provider.mutationLock(source).withLock {
                val generation = state.value.rootGeneration
                val (old, size) = provider.renameEpisode(source, anime, oldEpisode, newEpisode) ?: return@withContext
                withContext(NonCancellable) {
                    cache.renameEpisode(
                        provider.getSourceDirName(source),
                        provider.getAnimeDirName(anime.ogTitle),
                        old,
                        provider.getEpisodeDirName(newEpisode.name, newEpisode.scanlator),
                        generation,
                        size,
                    )
                }
            }
            Unit
        }

    fun statusFlow() = queueState.flatMapLatest { downloads ->
        downloads.map { download -> download.statusFlow.map { download } }.merge()
    }

    fun progressFlow() = queueState.flatMapLatest { downloads ->
        downloads.map { download -> download.progressFlow.map { download } }.merge()
    }
}
