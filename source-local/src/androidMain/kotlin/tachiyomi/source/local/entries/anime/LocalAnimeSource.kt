package tachiyomi.source.local.entries.anime

import android.content.Context
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.UnmeteredSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Hoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.util.lang.compareToCaseInsensitiveNaturalOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.ensureActive
import logcat.LogPriority
import rx.Observable
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.runAsObservable
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.source.local.filter.anime.AnimeOrderBy
import tachiyomi.source.local.image.anime.LocalAnimeBackgroundManager
import tachiyomi.source.local.image.anime.LocalAnimeCoverManager
import tachiyomi.source.local.image.anime.LocalEpisodeThumbnailManager
import tachiyomi.source.local.image.anime.episodeThumbnails
import tachiyomi.source.local.image.anime.extractVideoFrame
import tachiyomi.source.local.image.anime.findImage
import tachiyomi.source.local.image.anime.thumbnailStem
import tachiyomi.source.local.io.anime.AnimeFormat
import tachiyomi.source.local.io.anime.LocalAnimeSourceFileSystem
import kotlin.time.Duration.Companion.days

actual class LocalAnimeSource(
    private val context: Context,
    private val fileSystem: LocalAnimeSourceFileSystem,
    private val coverManager: LocalAnimeCoverManager = LocalAnimeCoverManager(context, fileSystem),
    private val backgroundManager: LocalAnimeBackgroundManager = LocalAnimeBackgroundManager(context, fileSystem),
    private val thumbnailManager: LocalEpisodeThumbnailManager = LocalEpisodeThumbnailManager(context, fileSystem),
    private val fetchTypeManager: LocalAnimeFetchTypeManager = LocalAnimeFetchTypeManager(context, fileSystem),
    private val allowHiddenFiles: () -> Boolean = { false },
) : AnimeCatalogueSource, UnmeteredSource {

    override val id: Long = ID
    override val lang = "other"
    override val name by lazy { context.stringResource(AYMR.strings.local_anime_source) }
    override val supportsLatest = true

    override fun toString() = name

    private val popularFilters by lazy { getFilterList() }
    private val latestFilters by lazy { AnimeFilterList(AnimeOrderBy.Latest(context)) }

    override fun getFilterList() = AnimeFilterList(AnimeOrderBy.Popular(context))

    override suspend fun getPopularAnime(page: Int) = getSearchAnime(page, "", popularFilters)

    override suspend fun getLatestUpdates(page: Int) = getSearchAnime(page, "", latestFilters)

    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage = withIOContext {
        val latest = filters === latestFilters
        val since = System.currentTimeMillis() - LATEST_THRESHOLD
        val selection = filters.filterIsInstance<AnimeOrderBy>().firstOrNull()?.state
        val order = if (selection?.index == 1) {
            compareBy(UniFile::lastModified)
        } else {
            compareBy<UniFile, String>(String.CASE_INSENSITIVE_ORDER) { it.name.orEmpty() }
        }
        val entries = fileSystem.getFilesInBaseDirectory()
            .animeDirectories()
            .filter { query.isBlank() || it.name.orEmpty().contains(query, ignoreCase = true) }
            .filter { !latest || it.lastModified() >= since }
            .sortedWith(if (selection?.ascending == false) order.reversed() else order)
            .map { async { loadAnime(it.name.orEmpty()) } }
            .awaitAll()

        AnimesPage(entries, false)
    }

    private fun List<UniFile>.animeDirectories(): List<UniFile> {
        val showHidden = allowHiddenFiles()
        return filter { it.isDirectory && !it.name.isNullOrEmpty() && (showHidden || !it.name.orEmpty().startsWith('.')) }
            .distinctBy { it.name }
    }

    private fun loadAnime(path: String): SAnime {
        val files = fileSystem.getFilesInAnimeDirectory(path)
        return SAnime.create().apply {
            title = path.substringAfterLast('/')
            url = path
            fetch_type = fetchTypeManager.find(files, showHiddenFolders = allowHiddenFiles())
            loadImages(files)
        }
    }

    private fun SAnime.loadImages(files: List<UniFile>) {
        files.findImage("cover")?.let { thumbnail_url = it.uri.toString() }
        files.findImage("background")?.let { background_url = it.uri.toString() }
    }

    override suspend fun getAnimeDetails(anime: SAnime): SAnime = withIOContext {
        val files = fileSystem.getFilesInAnimeDirectory(anime.url)
        anime.loadImages(files)
        LocalAnimeFetchUtils.readAnimeInfo(anime, files)
        anime
    }

    fun updateAnimeInfo(anime: SAnime) {
        val directory = fileSystem.getAnimeDirectory(anime.url) ?: return
        LocalAnimeFetchUtils.writeAnimeInfo(anime, directory)
    }

    override suspend fun getSeasonList(anime: SAnime): List<SAnime> = withIOContext {
        fileSystem.getFilesInAnimeDirectory(anime.url)
            .animeDirectories()
            .sortedWith { a, b -> a.name.orEmpty().compareToCaseInsensitiveNaturalOrder(b.name.orEmpty()) }
            .map { async { loadAnime("${anime.url}/${it.name}") } }
            .awaitAll()
    }

    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> = withIOContext {
        val files = fileSystem.getFilesInAnimeDirectory(anime.url)
        val metadata = LocalAnimeFetchUtils.readEpisodes(files)
        val episodes = files.filterNot { it.name.orEmpty().startsWith('.') }
            .filter(AnimeFormat::isSupported)
            .map { file -> LocalAnimeFetchUtils.episode(anime, file, metadata) to file }
            .sortedWith { (a), (b) ->
                val number = b.episode_number.compareTo(a.episode_number)
                if (number != 0) number else b.name.compareToCaseInsensitiveNaturalOrder(a.name)
            }

        // Reuse the first episode's frame for missing series artwork. Never overwrite custom images.
        anime.loadImages(files)
        val thumbnails = files.episodeThumbnails()
        val firstVideo = episodes.lastOrNull { AnimeFormat.canExtractFrame(it.second) }?.second
        var ffmpegAvailable = true
        for ((episode, file) in episodes) {
            ensureActive()
            if (episode.preview_url.isNullOrBlank()) {
                episode.preview_url = thumbnails[episode.thumbnailStem.lowercase()]?.uri?.toString()
            }
            if (!ffmpegAvailable || !AnimeFormat.canExtractFrame(file)) continue
            val needsCover = file == firstVideo && anime.thumbnail_url.isNullOrBlank()
            val needsBackground = file == firstVideo && anime.background_url.isNullOrBlank()
            val needsThumbnail = episode.preview_url.isNullOrBlank()
            if (!needsCover && !needsBackground && !needsThumbnail) continue

            try {
                val frame = file.extractVideoFrame(context) ?: continue
                if (needsThumbnail) thumbnailManager.update(anime, episode, frame.inputStream())
                if (needsCover) coverManager.update(anime, frame.inputStream())
                if (needsBackground) backgroundManager.update(anime, frame.inputStream())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "Could not extract artwork from ${file.name}" }
            } catch (e: Error) {
                // FFmpeg Kit wraps native loading failures in Error on first use.
                if (e !is LinkageError && e.cause !is UnsatisfiedLinkError) throw e
                logcat(LogPriority.WARN, e) { "FFmpeg Kit unavailable, skipping local artwork extraction" }
                ffmpegAvailable = false
            }
        }
        episodes.map { it.first }
    }

    override suspend fun getVideoList(episode: SEpisode): List<Video> = withIOContext {
        val file = fileSystem.getEpisodeFile(episode.url) ?: return@withIOContext emptyList()
        listOf(Video(videoUrl = file.uri.toString(), videoTitle = episode.name, initialized = true))
    }

    override suspend fun getHosterList(episode: SEpisode): List<Hoster> {
        val videos = getVideoList(episode)
        return if (videos.isEmpty()) emptyList() else videos.toHosterList()
    }

    override suspend fun getVideoList(hoster: Hoster) = hoster.videoList.orEmpty()

    @Deprecated("Use getPopularAnime")
    override fun fetchPopularAnime(page: Int) = runAsObservable { getPopularAnime(page) }

    @Deprecated("Use getLatestUpdates")
    override fun fetchLatestUpdates(page: Int) = runAsObservable { getLatestUpdates(page) }

    @Deprecated("Use getSearchAnime")
    override fun fetchSearchAnime(page: Int, query: String, filters: AnimeFilterList): Observable<AnimesPage> =
        runAsObservable { getSearchAnime(page, query, filters) }

    companion object {
        const val ID = 0L
        const val HELP_URL = "https://anikku-app.github.io/docs/guides/local-anime-source"

        private val LATEST_THRESHOLD = 7.days.inWholeMilliseconds
    }
}

fun AnimeSource.isLocal(): Boolean = id == LocalAnimeSource.ID
