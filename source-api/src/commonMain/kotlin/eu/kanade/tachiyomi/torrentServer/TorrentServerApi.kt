package eu.kanade.tachiyomi.torrentServer

import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.POST
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import uy.kohesive.injekt.injectLazy
import java.io.IOException

/** The host app owns the TorrServer process. Extensions only need to inspect a torrent. */
internal object TorrentServerApi {
    private val network: NetworkHelper by injectLazy()
    private val json = Json { ignoreUnknownKeys = true }

    fun addTorrent(link: String, title: String, poster: String, data: String, save: Boolean): Torrent {
        val payload = buildJsonObject {
            put("action", "add")
            put("link", link)
            put("title", title)
            put("poster", poster)
            put("data", data)
            put("saveToDb", save)
        }
        val request = POST(
            "http://127.0.0.1:8090/torrents",
            body = payload.toString().toRequestBody("application/json".toMediaType()),
        )
        return network.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("TorrServer returned HTTP ${response.code}")
            json.decodeFromString<Torrent>(response.body.string())
        }
    }

    @Serializable
    @Suppress("PropertyName")
    class Torrent(
        val title: String,
        val hash: String,
        val torrent_size: Long,
        val file_stats: List<FileStat>? = null,
        val trackers: List<String>? = null,
    )

    @Serializable
    class FileStat(val path: String, val id: Int? = null, val length: Long)
}
