package eu.kanade.tachiyomi.e2e.installer

import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.e2e.features.FeatureHttpServer
import eu.kanade.tachiyomi.network.GET
import fi.iki.elonen.NanoHTTPD
import okhttp3.Response
import org.json.JSONObject

/** Run the normal HTTP catalogue, detail, episode and hoster parsers before MPV gets a URL. */
internal class LoopbackAnimeSource(server: FeatureHttpServer, unique: String) : AnimeHttpSource() {
    override val name = "Local stream $unique"
    override val baseUrl = server.url
    override val supportsLatest = false
    override val supportsRelatedAnimes = false
    override val disableRelatedAnimesBySearch = true
    override val lang = "en"

    val title = "Test broadcast $unique"
    val videoUrl = "$baseUrl/bars.mp4"

    init {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val clip = assets.open("e2e/bars.mp4").use { it.readBytes() }
        server.respond = { call ->
            when (call.route) {
                "GET /popular" -> server.json("""{"url":"/show","title":"$title"}""")
                "GET /show" -> server.json("""{"url":"/show","title":"$title","description":"Loopback broadcast"}""")
                "GET /show/episodes" -> server.json("""{"name":"Episode 1","url":"/watch/1","number":1}""")
                "GET /watch/1" -> server.json("""{"host":"$baseUrl/host","name":"Test host"}""")
                "GET /host" -> server.json("""{"stream":"$videoUrl","title":"90p","token":"$unique"}""")
                "GET /bars.mp4" -> {
                    check(call.headers["x-episode-token"] == unique) { "Player lost the resolved video's headers" }
                    videoResponse(clip, call.headers["range"])
                }
                else -> error("Unexpected catalogue request ${call.route}")
            }
        }
    }

    override fun popularAnimeRequest(page: Int) = GET("$baseUrl/popular", headers)

    override fun popularAnimeParse(response: Response) = AnimesPage(listOf(animeDetailsParse(response)), false)

    override fun animeDetailsParse(response: Response): SAnime {
        val data = response.json()
        return SAnime.create().apply {
            url = data.getString("url")
            title = data.getString("title")
            fetch_type = FetchType.Episodes
            if (data.has("description")) description = data.getString("description")
        }
    }

    override fun episodeListRequest(anime: SAnime) = GET("$baseUrl${anime.url}/episodes", headers)

    override fun episodeListParse(response: Response) = listOf(episodeVideoParse(response))

    override fun episodeVideoParse(response: Response): SEpisode {
        val data = response.json()
        return SEpisode.create().apply {
            name = data.getString("name")
            url = data.getString("url")
            episode_number = data.getInt("number").toFloat()
        }
    }

    override fun hosterListParse(response: Response): List<Hoster> {
        val data = response.json()
        return listOf(Hoster(hosterUrl = data.getString("host"), hosterName = data.getString("name")))
    }

    override fun videoListParse(response: Response, hoster: Hoster) = videoListParse(response)

    override fun videoListParse(response: Response): List<Video> {
        val data = response.json()
        return listOf(
            Video(
                videoUrl = data.getString("stream"),
                videoTitle = data.getString("title"),
                headers = headers.newBuilder().set("X-Episode-Token", data.getString("token")).build(),
                initialized = true,
            ),
        )
    }

    override fun videoUrlParse(response: Response) = response.json().getString("stream")

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList) = popularAnimeRequest(page)

    override fun searchAnimeParse(response: Response) = popularAnimeParse(response)

    override fun latestUpdatesRequest(page: Int) = popularAnimeRequest(page)

    override fun latestUpdatesParse(response: Response) = popularAnimeParse(response)

    override fun seasonListParse(response: Response): List<SAnime> = error("Unexpected season list request")

    private fun Response.json() = use { JSONObject(it.body.string()) }

    private fun videoResponse(bytes: ByteArray, range: String?): NanoHTTPD.Response {
        val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toInt() ?: 0
        val end = (range?.substringAfter('-')?.toIntOrNull() ?: bytes.lastIndex).coerceAtMost(bytes.lastIndex)
        if (start !in 0..end) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "")
                .apply { addHeader("Content-Range", "bytes */${bytes.size}") }
        }
        val status = if (range == null) NanoHTTPD.Response.Status.OK else NanoHTTPD.Response.Status.PARTIAL_CONTENT
        val length = end - start + 1
        return NanoHTTPD.newFixedLengthResponse(status, "video/mp4", bytes.inputStream(start, length), length.toLong())
            .apply {
                addHeader("Accept-Ranges", "bytes")
                if (range != null) addHeader("Content-Range", "bytes $start-$end/${bytes.size}")
            }
    }
}
