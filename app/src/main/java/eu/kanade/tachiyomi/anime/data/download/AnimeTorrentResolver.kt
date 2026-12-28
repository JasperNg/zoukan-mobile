package eu.kanade.tachiyomi.anime.data.download

import android.content.Context
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.data.torrentServer.service.TorrentServerService
import eu.kanade.tachiyomi.torrentutils.TorrentUtils
import eu.kanade.tachiyomi.torrentutils.model.TorrentInfo
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

private const val TORRENT_HOST = "http://127.0.0.1:8090"

internal fun String.isTorrentUrl(): Boolean {
    val url = toHttpUrlOrNull()
    return startsWith("magnet:?", ignoreCase = true) ||
        url?.encodedPath?.endsWith(".torrent", ignoreCase = true) == true ||
        startsWith("$TORRENT_HOST/stream/")
}

/** Only sources declaring torrent support need the server during listing. A returned magnet
 * also starts it on demand, including for older extensions that omitted the feature metadata. */
class AnimeTorrentResolver(
    private val context: Context,
    private val extensions: AnimeExtensionManager,
) {
    private val startup = Mutex()
    private var requested = false

    suspend fun prepareSource(sourceId: Long) {
        // Some torrent-capable sources also offer plain HTTP, so allow them to load even if
        // the OS denied a foreground service start in the background.
        if (extensions.isTorrentSource(sourceId)) ensureStarted()
    }

    private suspend fun ensureStarted(): Boolean = startup.withLock {
        if (requested && TorrentServerService.wait(1)) return@withLock true
        requested = TorrentServerService.start(context) && TorrentServerService.setTrackersAndWait(20)
        requested
    }

    internal suspend fun stream(video: Video): Video = with(video) {
        if (!ensureStarted()) throw IOException("Torrent server did not respond")
        val local = videoUrl.takeIf { it.startsWith("$TORRENT_HOST/stream/") }?.toHttpUrl()
        val index = videoUrl.substringAfter('?', "").split('&')
            .firstOrNull { it.startsWith("index=") }
            ?.substringAfter('=')?.toIntOrNull()?.takeIf { it >= 0 } ?: 0
        val link = local?.queryParameter("link")?.let { "magnet:?xt=urn:btih:$it&index=$index" } ?: videoUrl
        val torrent = TorrentUtils.getTorrentInfo(link, videoTitle)
        copy(videoUrl = torrent.streamUrl(index), headers = null)
    }
}

internal fun TorrentInfo.streamUrl(index: Int): String {
    val fileName = files.firstOrNull { it.indexFile == index }?.path?.substringAfterLast('/') ?: title
    return TORRENT_HOST.toHttpUrl().newBuilder()
        .addPathSegment("stream")
        .addPathSegment(fileName)
        .addQueryParameter("link", hash)
        .addQueryParameter("index", index.toString())
        .addQueryParameter("play", null)
        .build()
        .toString()
}
