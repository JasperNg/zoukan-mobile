package eu.kanade.tachiyomi.anime.data.track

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
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import tachiyomi.anime.domain.track.model.Track
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import java.io.IOException

/** Reuse each tracker's OAuth refresh interceptor while targeting its anime endpoint. */
class AnimeTrackApi(private val network: NetworkHelper, private val preferences: PreferenceStore) {
    internal fun simklToken(): String = preferences.getString(Preference.privateKey("pref_mangasync_password_$SIMKL")).get()

    suspend fun update(track: Track, tracker: Tracker?, completed: Boolean, previousProgress: Int = 0) {
        if (track.trackerId == SIMKL) {
            val token = tracker?.getPassword() ?: simklToken()
            check(token.isNotBlank())
            for (page in simklProgressRequests(track, completed, previousProgress)) {
                val request = page.newBuilder()
                    .header("Authorization", "Bearer $token")
                    .header("simkl-api-key", SIMKL_CLIENT_ID)
                    .build()
                network.client.newCall(request).awaitSuccess().use {
                    val result = Json.parseToJsonElement(it.body.string()).jsonObject
                    if (result["not_found"]?.jsonObject?.values?.any { value -> value.toString() != "[]" } == true) {
                        throw IOException("Simkl did not recognize the anime")
                    }
                }
            }
            return
        }
        val interceptor = when (tracker) {
            is MyAnimeList -> MyAnimeListInterceptor(tracker)
            is Anilist -> AnilistInterceptor(tracker, tracker.getPassword())
            is Kitsu -> KitsuInterceptor(tracker)
            is Shikimori -> ShikimoriInterceptor(tracker)
            is Bangumi -> BangumiInterceptor(tracker)
            else -> error("Unsupported anime tracker")
        }
        val client = tracker.client.newBuilder().addInterceptor(interceptor).build()
        val request = progressRequest(track, completed, tracker.getUsername())
        client.newCall(request).awaitSuccess().use { response ->
            if (tracker is Anilist) {
                val result = Json.parseToJsonElement(response.body.string()).jsonObject
                if ("errors" in result || result["data"]?.jsonObject?.get("SaveMediaListEntry") == null) {
                    throw IOException("AniList rejected the episode update")
                }
            }
        }
    }

    internal companion object {
        const val SIMKL = 101L
        private const val SIMKL_CLIENT_ID = "f9911f4e260444a04e4939713995902a0f8168f57f548bda1907fc7196de6673"
    }
}

private const val HISTORY_BATCH_SIZE = 100

/** Simkl accepts episode lists. Send the new range in bounded batches, retaining prior watch history. */
internal fun simklProgressRequests(track: Track, completed: Boolean, previousProgress: Int): Sequence<Request> = sequence {
    val progress = track.lastEpisodeSeen.toInt()
    if (track.isMovie()) {
        yield(progressRequest(track, completed))
        return@sequence
    }
    var cursor = previousProgress.coerceAtLeast(0)
    while (cursor < progress) {
        val end = cursor + minOf(HISTORY_BATCH_SIZE, progress - cursor)
        yield(progressRequest(track.copy(lastChapterRead = end.toDouble()), completed, firstEpisode = cursor + 1))
        cursor = end
    }
}

private fun Track.isMovie() = "movies" in remoteUrl.split('/')

internal fun progressRequest(track: Track, completed: Boolean, username: String = "", firstEpisode: Int = 1): Request {
    val progress = track.lastEpisodeSeen.toInt()
    val id = track.remoteId
    val json = "application/json".toMediaType()
    val builder = Request.Builder()
    return when (track.trackerId) {
        1L -> {
            val body = FormBody.Builder()
                .add("status", if (completed) "completed" else "watching")
                .add("num_watched_episodes", progress.toString())
                .build()
            builder.url("https://api.myanimelist.net/v2/anime/$id/my_list_status").put(body)
        }
        2L -> {
            val body = buildJsonObject {
                put(
                    "query",
                    "mutation UpdateAnime(\$id: Int, \$progress: Int, \$status: MediaListStatus) " +
                        "{ SaveMediaListEntry(mediaId: \$id, progress: \$progress, status: \$status) { id progress } }",
                )
                putJsonObject("variables") {
                    put("id", id)
                    put("progress", progress)
                    put("status", if (completed) "COMPLETED" else "CURRENT")
                }
            }
            builder.url("https://graphql.anilist.co/").post(body.toString().toRequestBody(json))
        }
        3L -> {
            val entryId = requireNotNull(track.libraryId)
            val body = buildJsonObject {
                putJsonObject("data") {
                    put("type", "libraryEntries")
                    put("id", entryId)
                    putJsonObject("attributes") {
                        put("status", if (completed) "completed" else "current")
                        put("progress", progress)
                    }
                }
            }
            builder.url("https://kitsu.app/api/edge/library-entries/$entryId")
                .patch(body.toString().toRequestBody("application/vnd.api+json".toMediaType()))
        }
        4L -> {
            val body = buildJsonObject {
                putJsonObject("user_rate") {
                    put("user_id", username)
                    put("target_id", id)
                    put("target_type", "Anime")
                    put("episodes", progress)
                    put("status", if (completed) "completed" else "watching")
                }
            }
            builder.url("${ShikimoriApi.BASE_URL}/api/v2/user_rates").post(body.toString().toRequestBody(json))
        }
        5L -> {
            // Patch the existing collection in one request, leaving rating and privacy unchanged.
            val body = buildJsonObject {
                put("type", if (completed) Bangumi.COMPLETED else Bangumi.READING)
                put("ep_status", progress)
            }
            builder.url("https://api.bgm.tv/v0/users/-/collections/$id").patch(body.toString().toRequestBody(json))
        }
        AnimeTrackApi.SIMKL -> {
            val movie = track.isMovie()
            val body = buildJsonObject {
                putJsonArray(if (movie) "movies" else "shows") {
                    addJsonObject {
                        putJsonObject("ids") { put("simkl", id) }
                        if (!movie) {
                            putJsonArray("seasons") {
                                addJsonObject {
                                    put("number", 1)
                                    putJsonArray("episodes") {
                                        for (episode in firstEpisode..progress) addJsonObject { put("number", episode) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            builder.url("https://api.simkl.com/sync/history").post(body.toString().toRequestBody(json))
        }
        else -> error("Unsupported anime tracker")
    }.build()
}
