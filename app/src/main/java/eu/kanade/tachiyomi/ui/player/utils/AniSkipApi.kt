package eu.kanade.tachiyomi.ui.player.utils

import eu.kanade.tachiyomi.animesource.model.ChapterType
import eu.kanade.tachiyomi.animesource.model.TimeStamp
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.network.await
import eu.kanade.tachiyomi.network.jsonMime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// Based on Anikku and https://github.com/saikou-app/saikou/blob/main/app/src/main/java/ani/saikou/others/AniSkip.kt
internal class AniSkipApi(private val client: OkHttpClient = Injekt.get<NetworkHelper>().client) {
    suspend fun getResult(malId: Long, episodeNumber: Int, episodeLength: Long): List<TimeStamp>? {
        if (episodeLength <= 0) return null
        val url = "https://api.aniskip.com/v2/skip-times/$malId/$episodeNumber?types[]=ed" +
            "&types[]=mixed-ed&types[]=mixed-op&types[]=op&types[]=recap&episodeLength=$episodeLength"
        return client.newCall(GET(url)).await().use { response ->
            if (!response.isSuccessful) return null
            parseSkipTimes(response.body.string(), episodeLength)
        }
    }

    suspend fun getMalIdFromAL(id: Long): Long? {
        val query = buildJsonObject { put("query", "query { Media(id: $id) { idMal } }") }
        val request = POST("https://graphql.anilist.co", body = query.toString().toRequestBody(jsonMime))
        return client.newCall(request).await().use { response ->
            if (!response.isSuccessful) return null
            parseMalId(response.body.string())
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        internal fun parseMalId(body: String): Long? {
            val document = json.parseToJsonElement(body) as? JsonObject ?: return null
            val data = document["data"] as? JsonObject ?: return null
            val media = data["Media"] as? JsonObject ?: return null
            return (media["idMal"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 }
        }

        internal fun parseSkipTimes(body: String, episodeLength: Long): List<TimeStamp> {
            val response = json.decodeFromString<AniSkipResponse>(body)
            if (!response.found) return emptyList()
            return response.results.orEmpty().mapNotNull { stamp ->
                val (start, end) = stamp.interval
                if (!start.isFinite() || !end.isFinite() || start < 0 || start >= episodeLength || end <= start) {
                    return@mapNotNull null
                }
                val (name, type) = when (stamp.skipType) {
                    "op" -> "Opening" to ChapterType.Opening
                    "ed", "mixed-ed" -> "Ending" to ChapterType.Ending
                    "recap" -> "Recap" to ChapterType.Recap
                    "mixed-op" -> "Mixed-op" to ChapterType.MixedOp
                    else -> return@mapNotNull null
                }
                TimeStamp(start, end.coerceAtMost(episodeLength.toDouble()), name, type)
            }
        }
    }
}

@Serializable
private data class AniSkipResponse(
    val found: Boolean,
    val results: List<Stamp>? = null,
)

@Serializable
private data class Stamp(
    val interval: AniSkipInterval,
    val skipType: String,
)

@Serializable
private data class AniSkipInterval(
    val startTime: Double,
    val endTime: Double,
)
