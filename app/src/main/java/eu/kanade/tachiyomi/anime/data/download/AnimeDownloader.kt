package eu.kanade.tachiyomi.anime.data.download

import android.content.Context
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.anime.data.download.model.AnimeDownload
import eu.kanade.tachiyomi.animesource.model.Video
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Response
import java.io.IOException

/** Transfer a single episode. A successful directory rename publishes a complete, playable download. */
class AnimeDownloader(
    private val context: Context,
    private val provider: AnimeDownloadProvider,
    private val cache: AnimeDownloadCache,
    private val torrents: AnimeTorrentResolver,
) {
    suspend fun download(download: AnimeDownload) = withContext(Dispatchers.IO) {
        val generation = cache.state.value.rootGeneration
        val episode = download.episode
        val title = download.anime.ogTitle
        val source = download.source
        val name = provider.getEpisodeDirName(episode.name, episode.scanlator)
        suspend fun publish(directory: String, size: Long) = withContext(NonCancellable) {
            check(
                cache.addEpisode(
                    provider.getSourceDirName(source),
                    provider.getAnimeDirName(title),
                    directory,
                    size,
                    sourceId = source.id,
                    animeId = download.anime.id,
                    generation = generation,
                ),
            ) { "Download root changed" }
            download.progress = 100
        }
        val lock = provider.mutationLock(source)
        lock.withLock {
            val existing = provider.findEpisodeDir(episode.name, episode.scanlator, title, source)
            existing?.videoFile()?.let { file ->
                publish(checkNotNull(existing.name), file.length())
                return@withContext
            }
            // An interrupted legacy transfer can leave an empty episode folder. Never overwrite user files.
            if (existing != null && (existing.listFiles()?.isEmpty() != true || !existing.delete())) {
                throw IOException("Episode folder already contains other files")
            }
        }
        if (download.video?.initialized != true) torrents.prepareSource(source.id)
        val parent = provider.getAnimeDir(title, source)
        val tempName = ".anime-${episode.id}$TMP_DIR_SUFFIX"
        val tmp = parent.createDirectory(tempName) ?: throw IOException("Cannot create temporary download directory")
        var complete = false
        var size = 0L
        try {
            for (attempt in 0..MAX_RETRIES) {
                currentCoroutineContext().ensureActive()
                download.progress = 0
                tmp.findFile(PART)?.delete()
                val file = tmp.createFile(PART) ?: throw IOException("Cannot create temporary video")
                try {
                    val extension = transfer(download, download.resolveVideo(), file)
                    currentCoroutineContext().ensureActive()
                    size = file.length()
                    if (size <= 0 || !file.renameTo("video.$extension")) {
                        throw IOException("Could not finalize downloaded video")
                    }
                    break
                } catch (e: IOException) {
                    if (attempt == MAX_RETRIES) throw e
                    delay(2_000L shl attempt)
                }
            }
            currentCoroutineContext().ensureActive()
            lock.withLock {
                check(cache.state.value.rootGeneration == generation) { "Download root changed" }
                if (parent.findFile(name) != null || !tmp.renameTo(name)) {
                    throw IOException("Could not publish downloaded episode")
                }
                complete = true
                publish(name, size)
            }
        } finally {
            if (!complete) tmp.delete()
        }
    }

    private suspend fun transfer(download: AnimeDownload, video: Video, target: UniFile): String {
        if (video.videoUrl.isTorrentUrl()) {
            download.remux(context, torrents.stream(video), Headers.EMPTY, target)
            return "mkv"
        }
        val headers = video.headers ?: download.source.headers
        if (!download.changeDownloader && !video.needsRemux()) {
            download.source.getVideo(download.source.safeVideoRequest(video), download).use { response ->
                val type = response.body.contentType()?.toString()
                if (!video.needsRemux(type) && !response.isPlaylist()) {
                    if (type?.startsWith("text/") == true || type?.contains("application/json") == true) {
                        throw IOException("Source did not return a video")
                    }
                    response.copyTo(target)
                    return videoExtension(video.videoUrl, type)
                }
            }
        }
        download.remux(context, video, headers, target)
        return "mkv"
    }

    private fun Response.isPlaylist(): Boolean {
        val prefix = peekBody(256).string().trimStart()
        return prefix.startsWith("#EXTM3U") || prefix.contains("<MPD")
    }

    private suspend fun Response.copyTo(target: UniFile) {
        val expected = body.contentLength()
        if (code == 206 && (expected <= 0 || header("Content-Range") != "bytes 0-${expected - 1}/$expected")) {
            throw IOException("Source returned only part of the video")
        }
        var total = 0L
        body.byteStream().use { input ->
            target.openOutputStream().buffered().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count == -1) break
                    output.write(buffer, 0, count)
                    total += count
                }
            }
        }
        if (total == 0L || (expected >= 0 && expected != total)) throw IOException("Incomplete video download")
    }

    private fun videoExtension(url: String, mime: String?): String {
        val extension = url.toHttpUrl().pathSegments.last().substringAfterLast('.').lowercase()
        return when {
            extension in VIDEO_EXTENSIONS -> extension
            mime?.contains("webm") == true -> "webm"
            mime?.contains("matroska") == true -> "mkv"
            else -> "mp4"
        }
    }

    companion object {
        const val TMP_DIR_SUFFIX = ".tmp"
        private const val MAX_RETRIES = 3
        private const val PART = "video.part"
    }
}
