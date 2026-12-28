package eu.kanade.tachiyomi.anime.ui.detail

import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.anilist.Anilist
import eu.kanade.tachiyomi.data.track.anilist.AnilistInterceptor
import eu.kanade.tachiyomi.data.track.bangumi.Bangumi
import eu.kanade.tachiyomi.data.track.bangumi.BangumiInterceptor
import eu.kanade.tachiyomi.data.track.kitsu.Kitsu
import eu.kanade.tachiyomi.data.track.kitsu.KitsuInterceptor
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeList
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeListInterceptor
import eu.kanade.tachiyomi.data.track.shikimori.Shikimori
import eu.kanade.tachiyomi.data.track.shikimori.ShikimoriApi
import eu.kanade.tachiyomi.data.track.shikimori.ShikimoriInterceptor
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

internal data class AnimeMatch(
    val remoteId: Long,
    val title: String,
    val episodes: Long,
    val url: String,
    val thumbnail: String?,
)

internal data class RemoteProgress(val seen: Long, val libraryId: Long? = null, val score: Double = 0.0)

private const val MAL = "https://api.myanimelist.net/v2/anime"
private const val ANILIST = "https://graphql.anilist.co/"
private const val KITSU = "https://kitsu.app/api/edge"
private const val SHIKI = ShikimoriApi.BASE_URL
private const val BANGUMI = "https://api.bgm.tv/v0"

/**
 * Anikku anime endpoints using the same authenticated clients as AnimeTrackApi.
 * Tracker.search and Tracker.bind in this app use manga endpoints and the manga database.
 */
internal class AnimeTrackerCatalogue(private val tracker: Tracker) {
    private val client = tracker.client.newBuilder().addInterceptor(
        when (tracker) {
            is MyAnimeList -> MyAnimeListInterceptor(tracker)
            is Anilist -> AnilistInterceptor(tracker, tracker.getPassword())
            is Kitsu -> KitsuInterceptor(tracker)
            is Shikimori -> ShikimoriInterceptor(tracker)
            is Bangumi -> BangumiInterceptor(tracker)
            else -> error("Unsupported anime tracker")
        },
    ).build()

    private suspend fun request(request: Request): JsonElement {
        return client.newCall(request).awaitSuccess().use {
            val raw = it.body.string()
            if (raw.isBlank()) return@use JsonObject(emptyMap())
            val result = Json.parseToJsonElement(raw)
            if (result is JsonObject && "errors" in result) throw IOException("${tracker.name} rejected the request")
            result
        }
    }

    private suspend fun get(url: String, vararg parameters: Pair<String, String>): JsonElement {
        val address = url.toHttpUrl().newBuilder()
        parameters.forEach { (name, value) -> address.addQueryParameter(name, value) }
        return request(Request.Builder().url(address.build()).build())
    }

    private suspend fun post(url: String, payload: JsonObject): JsonObject {
        val mime = if (tracker is Kitsu) "application/vnd.api+json" else "application/json"
        return request(
            Request.Builder().url(url).post(payload.toString().toRequestBody(mime.toMediaType())).build(),
        ).jsonObject
    }

    private suspend fun aniList(query: String, variables: JsonObject): JsonObject = post(
        ANILIST,
        buildJsonObject {
            put("query", query)
            put("variables", variables)
        },
    ).getValue("data").jsonObject

    suspend fun search(query: String): List<AnimeMatch> {
        val items = when (tracker) {
            is MyAnimeList -> get(MAL, "q" to query.take(64), "fields" to "num_episodes,main_picture", "limit" to "20")
                .jsonObject.objects("data").mapNotNull { it.obj("node") }
            is Anilist -> aniList(
                "query(\$title:String!){Page(perPage:20){media(search:\$title,type:ANIME){" +
                    "id title{userPreferred} coverImage{large} episodes}}}",
                buildJsonObject { put("title", query) },
            ).getValue("Page").jsonObject.objects("media")
            is Kitsu -> get("$KITSU/anime", "filter[text]" to query, "page[limit]" to "20").jsonObject.objects("data")
            is Shikimori -> get("$SHIKI/api/animes", "search" to query, "limit" to "20", "order" to "popularity").objects()
            is Bangumi -> post(
                "$BANGUMI/search/subjects?limit=20",
                buildJsonObject {
                    put("keyword", query)
                    put("sort", "match")
                    putJsonObject("filter") { putJsonArray("type") { add(2) } }
                },
            ).objects("data")
            else -> emptyList()
        }
        return items.mapNotNull { parseAnimeMatch(tracker.id, it) }
    }

    suspend fun recommendations(remoteId: Long): List<AnimeMatch> {
        val nodes = when (tracker) {
            is MyAnimeList -> get("$MAL/$remoteId", "fields" to "recommendations").jsonObject
                .objects("recommendations").mapNotNull { it.obj("node") }
            is Anilist -> aniList(
                "query(\$id:Int!){Media(id:\$id,type:ANIME){recommendations(perPage:15,sort:RATING_DESC){" +
                    "nodes{mediaRecommendation{id title{userPreferred} coverImage{large} episodes}}}}}",
                buildJsonObject { put("id", remoteId) },
            ).obj("Media")?.obj("recommendations")?.objects("nodes").orEmpty().mapNotNull { it.obj("mediaRecommendation") }
            else -> emptyList()
        }
        return nodes.mapNotNull { parseAnimeMatch(tracker.id, it) }
    }

    suspend fun progress(id: Long): RemoteProgress? = when (tracker) {
        is MyAnimeList -> get("$MAL/$id", "fields" to "my_list_status").jsonObject.obj("my_list_status")?.let {
            RemoteProgress(it.number("num_episodes_watched"), score = it.number("score").toDouble())
        }
        is Anilist -> aniList(
            "query(\$id:Int!){Media(id:\$id,type:ANIME){mediaListEntry{id progress score(format:POINT_10)}}}",
            buildJsonObject { put("id", id) },
        ).obj("Media")?.obj("mediaListEntry")?.let {
            RemoteProgress(it.number("progress"), it.number("id"), it.text("score")?.toDoubleOrNull() ?: 0.0)
        }
        is Kitsu -> get(
            "$KITSU/library-entries",
            "filter[anime_id]" to id.toString(),
            "filter[user_id]" to tracker.getPassword(),
        ).jsonObject.objects("data").firstOrNull()?.let {
            val attributes = it.getValue("attributes").jsonObject
            RemoteProgress(attributes.number("progress"), it.number("id"), attributes.number("ratingTwenty") / 2.0)
        }
        is Shikimori -> get(
            "$SHIKI/api/v2/user_rates",
            "user_id" to tracker.getUsername(),
            "target_type" to "Anime",
            "target_id" to id.toString(),
        ).objects().firstOrNull()?.let {
            RemoteProgress(it.number("episodes"), it.number("id"), it.number("score").toDouble())
        }
        is Bangumi -> try {
            val user = "$BANGUMI/users".toHttpUrl().newBuilder().addPathSegment(tracker.getUsername()).build()
            val row = get("$user/collections/$id").jsonObject
            RemoteProgress(row.number("ep_status"), score = row.number("rate").toDouble())
        } catch (e: HttpException) {
            if (e.code == 404) null else throw e
        }
        else -> error("Unsupported anime tracker")
    }

    // These services need an existing collection entry before accepting the progress PATCH.
    suspend fun createCollection(id: Long): Long? = when (tracker) {
        is Kitsu -> {
            val entry = post(
                "$KITSU/library-entries",
                buildJsonObject {
                    putJsonObject("data") {
                        put("type", "libraryEntries")
                        putJsonObject("attributes") { put("status", "planned") }
                        putJsonObject("relationships") {
                            putJsonObject("user") {
                                putJsonObject("data") {
                                    put("id", tracker.getPassword())
                                    put("type", "users")
                                }
                            }
                            putJsonObject("media") {
                                putJsonObject("data") {
                                    put("id", id)
                                    put("type", "anime")
                                }
                            }
                        }
                    }
                },
            ).getValue("data").jsonObject
            requireNotNull(entry.text("id")?.toLongOrNull())
        }
        is Bangumi -> {
            post("$BANGUMI/users/-/collections/$id", buildJsonObject { put("type", Bangumi.PLAN_TO_READ) })
            null
        }
        else -> null
    }
}

internal fun parseAnimeMatch(trackerId: Long, node: JsonObject): AnimeMatch? {
    val id = node.number("id").takeIf { it > 0L } ?: return null
    return when (trackerId) {
        1L -> AnimeMatch(
            id,
            node.text("title") ?: return null,
            node.number("num_episodes"),
            "https://myanimelist.net/anime/$id",
            node.obj("main_picture")?.text("medium"),
        )
        2L -> AnimeMatch(
            id,
            node.obj("title")?.text("userPreferred") ?: return null,
            node.number("episodes"),
            "https://anilist.co/anime/$id",
            node.obj("coverImage")?.text("large"),
        )
        3L -> {
            val attributes = node.obj("attributes") ?: return null
            AnimeMatch(
                id,
                attributes.text("canonicalTitle") ?: return null,
                attributes.number("episodeCount"),
                "https://kitsu.app/anime/$id",
                attributes.obj("posterImage")?.text("small"),
            )
        }
        4L -> AnimeMatch(
            id,
            node.text("name") ?: return null,
            node.number("episodes"),
            "$SHIKI/animes/$id",
            node.obj("image")?.text("preview")?.let { SHIKI.toHttpUrl().resolve(it)?.toString() },
        )
        5L -> AnimeMatch(
            id,
            node.text("name_cn") ?: node.text("name") ?: return null,
            node.number("eps"),
            "https://bgm.tv/subject/$id",
            node.obj("images")?.text("common"),
        )
        else -> null
    }
}

private fun JsonObject.obj(key: String) = this[key] as? JsonObject
private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
private fun JsonObject.number(key: String) = text(key)?.toLongOrNull() ?: 0L
private fun JsonElement?.objects() = (this as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
private fun JsonObject.objects(key: String) = this[key].objects()
