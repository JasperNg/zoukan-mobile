package eu.kanade.tachiyomi.anime.data.download

import android.content.Context
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.anime.data.download.model.AnimeDownload
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal fun Video.needsRemux(contentType: String? = null): Boolean {
    val path = videoUrl.toHttpUrlOrNull()?.encodedPath?.lowercase().orEmpty()
    return path.endsWith(".m3u8") || path.endsWith(".mpd") ||
        contentType?.contains("mpegurl", ignoreCase = true) == true ||
        contentType?.contains("dash+xml", ignoreCase = true) == true ||
        subtitleTracks.isNotEmpty() || audioTracks.isNotEmpty() ||
        ffmpegStreamArgs.isNotEmpty() || ffmpegVideoArgs.isNotEmpty()
}

/** Pass separate arguments directly to FFmpeg. URLs, language names and headers are never parsed as a command. */
internal fun Video.ffmpegArguments(
    headers: Headers,
    output: String,
    proxyUrlFor: (String) -> String? = { null },
): Array<String> = buildList {
    val origin = videoUrl.toHttpUrl()

    fun options(pairs: List<Pair<String, String>>) {
        for ((option, value) in pairs) {
            val key = option.removePrefix("-")
            if (key == "http_proxy") continue
            require(key.matches(Regex("[a-zA-Z0-9_:.-]+")) && key !in setOf("i", "protocol_whitelist"))
            add("-$key")
            if (value.isNotBlank()) add(value)
        }
    }

    fun input(url: String) {
        val input = url.toHttpUrl()
        val proxy = proxyUrlFor(url)
        val protocols = "http,https,tcp,tls,crypto,data"
        addAll(listOf("-protocol_whitelist", if (proxy == null) protocols else "$protocols,httpproxy"))
        if (headers.size > 0) {
            val sameOrigin = input.host == origin.host && input.scheme == origin.scheme && input.port == origin.port
            val safeHeaders = headers.filter { (key, _) ->
                sameOrigin || key.lowercase() in setOf("referer", "origin", "user-agent", "accept-language")
            }
            if (safeHeaders.isNotEmpty()) {
                add("-headers")
                add(safeHeaders.joinToString("") { "${it.first}: ${it.second}\r\n" })
            }
        }
        if (proxy != null) addAll(listOf("-http_proxy", proxy))
        addAll(listOf("-i", input.toString()))
    }

    addAll(listOf("-nostdin", "-y", "-loglevel", "error"))
    options(ffmpegStreamArgs)
    input(videoUrl)
    subtitleTracks.forEach { input(it.url) }
    audioTracks.forEach { input(it.url) }
    addAll(listOf("-map", "0:v:0"))
    audioTracks.forEachIndexed { index, track ->
        addAll(listOf("-map", "${index + 1 + subtitleTracks.size}:a:0", "-metadata:s:a:$index", "title=${track.lang}"))
    }
    addAll(listOf("-map", "0:a?"))
    subtitleTracks.forEachIndexed { index, track ->
        addAll(listOf("-map", "${index + 1}:s:0", "-metadata:s:s:$index", "title=${track.lang}"))
    }
    addAll(listOf("-map", "0:s?", "-map", "0:t?", "-f", "matroska", "-c", "copy"))
    options(ffmpegVideoArgs)
    add(output)
}.toTypedArray()

internal suspend fun AnimeDownload.remux(
    context: Context,
    video: Video,
    headers: Headers,
    target: UniFile,
) = coroutineScope {
    val destination = if (target.uri.scheme == "content") {
        FFmpegKitConfig.getSafParameter(context, target.uri, "rw")
    } else {
        requireNotNull(target.uri.path)
    }
    val network = Injekt.get<NetworkHelper>()
    val owner = coroutineContext.job
    val arguments = video.ffmpegArguments(headers, destination) { network.proxyUrlFor(it, owner) }
    progress = -1
    suspendCancellableCoroutine<Unit> { continuation ->
        val session = FFmpegKit.executeWithArgumentsAsync(
            arguments,
            { result ->
                if (result.returnCode?.isValueSuccess == true) {
                    continuation.resume(Unit)
                } else {
                    continuation.resumeWithException(IOException("Could not remux anime video"))
                }
            },
            {},
            { stats ->
                if (episode.totalSeconds > 0) {
                    progress = (stats.time / 10 / episode.totalSeconds).toInt().coerceIn(0, 99)
                }
            },
        )
        continuation.invokeOnCancellation { session.cancel() }
    }
}
