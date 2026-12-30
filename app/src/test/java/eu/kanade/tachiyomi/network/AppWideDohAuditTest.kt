package eu.kanade.tachiyomi.network

import eu.kanade.tachiyomi.anime.data.download.ffmpegArguments
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.ui.player.configuredOptionNames
import eu.kanade.tachiyomi.ui.player.mpvHttpProxyOption
import io.kotest.matchers.shouldBe
import okhttp3.Headers.Companion.headersOf
import org.junit.jupiter.api.Test

class AppWideDohAuditTest {
    private val proxy = "http://127.0.0.1:49123"

    @Test
    fun `FFmpeg applies the proxy per remote HLS DASH and sidecar input`() {
        for (extension in listOf("m3u8", "mpd")) {
            val video = Video(
                videoUrl = "https://cdn.example/stream.$extension",
                subtitleTracks = listOf(Track("http://127.0.0.1/sub.ass", "Sub")),
                audioTracks = listOf(Track("http://music.example/audio.aac", "Audio")),
            )
            val args = video.ffmpegArguments(headersOf(), "out.mkv") { url ->
                if (url.contains("127.0.0.1")) null else proxy
            }.toList()
            args.count { it == "-http_proxy" } shouldBe 2
            args.windowed(4).filter { it[0] == "-http_proxy" } shouldBe listOf(
                listOf("-http_proxy", proxy, "-i", video.videoUrl),
                listOf("-http_proxy", proxy, "-i", video.audioTracks.single().url),
            )
            args.count { it.endsWith(",httpproxy") } shouldBe 2

            val disabled = video.ffmpegArguments(headersOf(), "out.mkv") { null }
            disabled.contains("-http_proxy") shouldBe false
            disabled.count { it == "-i" } shouldBe 3
        }
    }

    @Test
    fun `MPV sets and clears the per-load proxy and respects explicit user configuration`() {
        val remote = "https://cdn.example/video.mp4"
        val options = configuredOptionNames("# http-proxy=http://ignored\nhwdec=no")
        mpvHttpProxyOption(options, remote) { if (it == remote) proxy else null } shouldBe ("http-proxy" to proxy)
        for (url in listOf(remote, "file:///clip.mkv", "http://127.0.0.1/video")) {
            mpvHttpProxyOption(options, url) { null } shouldBe ("http-proxy" to "")
        }
        val configured = configuredOptionNames("--http-proxy = http://myproxy.lan:8090")
        mpvHttpProxyOption(configured, remote) { error("Should not start the proxy") } shouldBe null
    }
}
