package eu.kanade.tachiyomi.e2e.features

import eu.kanade.tachiyomi.anime.data.track.AnimeTrackApi
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.util.concurrent.ConcurrentHashMap

/** The linked fixture has remote ID 42, list entry 84 and initial server progress 1. */
internal class TrackerEndpoints(private val anime: Boolean, private val token: (Long) -> String) {
    val updates = ConcurrentHashMap<Long, Int>()
    private val media = if (anime) "anime" else "manga"

    fun reply(call: FeatureHttpServer.Call): String {
        val tracker = when (val host = call.headers["x-tracker-host"]) {
            "api.myanimelist.net" -> 1L
            "graphql.anilist.co" -> 2L
            "kitsu.app" -> 3L
            "shikimori.io" -> 4L
            "api.bgm.tv" -> 5L
            "api.mangaupdates.com" -> 7L
            "api.simkl.com" -> AnimeTrackApi.SIMKL
            else -> error("Unexpected tracker host $host")
        }
        assertEquals("Bearer ${token(tracker)}", call.headers["authorization"])
        fun update(progress: Int, response: String = "{}"): String {
            check(updates.putIfAbsent(tracker, progress) == null) { "Duplicate update to tracker $tracker" }
            return response
        }

        return when (call.route) {
            "GET /v2/$media/42" -> if (anime) {
                """{"my_list_status":{"num_episodes_watched":1,"score":7}}"""
            } else {
                """{"num_chapters":12,"my_list_status":${malStatus(1)}}"""
            }
            "PUT /v2/$media/42/my_list_status" -> {
                val field = if (anime) "num_watched_episodes" else "num_chapters_read"
                val progress = call.body.split('&').single { it.startsWith("$field=") }.substringAfter('=').toInt()
                update(progress, if (anime) "{}" else malStatus(progress))
            }
            "POST /" -> {
                val query = JSONObject(call.body).getString("query")
                val variables = JSONObject(call.body).getJSONObject("variables")
                if ("SaveMediaListEntry" in query) {
                    assertTrue((if (anime) "UpdateAnime" else "UpdateManga") in query)
                    assertEquals(if (anime) 42 else 84, variables.getInt(if (anime) "id" else "listId"))
                    val progress = variables.getInt("progress")
                    update(progress, """{"data":{"SaveMediaListEntry":{"id":84,"progress":$progress}}}""")
                } else if (anime) {
                    assertEquals(42, variables.getInt("id"))
                    """{"data":{"Media":{"mediaListEntry":{"id":84,"progress":1,"score":7}}}}"""
                } else {
                    assertEquals(42, variables.getInt("manga_id"))
                    aniListManga()
                }
            }
            "GET /api/edge/library-entries" -> {
                if (anime) {
                    assertEquals("42", call.parameters["filter[anime_id]"]?.single())
                    assertEquals("1234", call.parameters["filter[user_id]"]?.single())
                }
                """
                    {"data":[{"id":84,"attributes":{"status":"current","startedAt":null,"finishedAt":null,
                    "progress":1,"ratingTwenty":14,"private":false}}],"included":[{"id":42,"attributes":{
                    "canonicalTitle":"Manga #3","chapterCount":12,"mangaType":"manga","posterImage":null,
                    "synopsis":null,"startDate":null,"status":"current"}}]}
                """.trimIndent()
            }
            "PATCH /api/edge/library-entries/84" -> {
                val attributes = JSONObject(call.body).getJSONObject("data").getJSONObject("attributes")
                update(attributes.getInt("progress"))
            }
            "GET /api/mangas/42" -> """
                {"id":42,"name":"Manga #4","chapters":12,"image":{"preview":"/cover"},"score":7,
                "url":"/mangas/42","status":"ongoing","kind":"manga","aired_on":null}
            """.trimIndent()
            "GET /api/v2/user_rates" -> {
                assertEquals(if (anime) "Anime" else "Manga", call.parameters["target_type"]?.single())
                assertEquals("42", call.parameters["target_id"]?.single())
                val field = if (anime) "episodes" else "chapters"
                """[{"id":84,"$field":1,"score":7,"status":"watching"}]"""
            }
            "POST /api/v2/user_rates" -> {
                val rate = JSONObject(call.body).getJSONObject("user_rate")
                assertEquals(42, rate.getInt("target_id"))
                assertEquals(if (anime) "Anime" else "Manga", rate.getString("target_type"))
                update(rate.getInt(if (anime) "episodes" else "chapters"), """{"id":84}""")
            }
            "GET /v0/users/1234/collections/42" ->
                """{"type":3,"ep_status":1,"rate":7,"subject":{"eps":12,"volumes":1}}"""
            "PATCH /v0/users/-/collections/42" -> update(JSONObject(call.body).getInt("ep_status"))
            "GET /v1/lists/series/42" -> """{"list_id":0,"status":{"chapter":1}}"""
            "GET /v1/series/42/rating" -> """{"rating":7}"""
            "PUT /v1/series/42/rating" -> "{}"
            "POST /v1/lists/series/update" -> {
                val row = JSONArray(call.body).getJSONObject(0)
                assertEquals(42, row.getJSONObject("series").getInt("id"))
                update(row.getJSONObject("status").getInt("chapter"))
            }
            "POST /sync/history" -> {
                assertTrue(anime && !call.headers["simkl-api-key"].isNullOrBlank())
                val show = JSONObject(call.body).getJSONArray("shows").getJSONObject(0)
                assertEquals(42, show.getJSONObject("ids").getInt("simkl"))
                val episodes = show.getJSONArray("seasons").getJSONObject(0).getJSONArray("episodes")
                val numbers = List(episodes.length()) { episodes.getJSONObject(it).getInt("number") }
                assertEquals(listOf(1, 2), numbers)
                update(numbers.last())
            }
            else -> error("Unexpected tracker request ${call.route}")
        }
    }

    private fun malStatus(progress: Int) = """
        {"is_rereading":false,"status":"reading","num_chapters_read":$progress,
        "score":7,"start_date":null,"finish_date":null}
    """.trimIndent()

    private fun aniListManga(): String {
        val date = """{"year":null,"month":null,"day":null}"""
        return """
            {"data":{"Page":{"mediaList":[{"id":84,"status":"CURRENT","scoreRaw":70,"progress":1,
            "startedAt":$date,"completedAt":$date,"private":false,"media":{"id":42,
            "title":{"userPreferred":"Manga #2"},"coverImage":{"large":""},"description":null,
            "format":"MANGA","status":"RELEASING","startDate":$date,"chapters":12,
            "averageScore":70,"staff":{"edges":[]}}}]}}}
        """.trimIndent()
    }
}
