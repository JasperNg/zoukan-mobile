package eu.kanade.tachiyomi.torrentutils

import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.torrentutils.model.DeadTorrentException
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingleton
import java.net.SocketTimeoutException

class TorrentUtilsTest {
    @Test
    fun `Extension inspection requests metadata without saving the torrent and maps timeouts`() {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("http://127.0.0.1:8090/torrents", request.url.toString())
            val buffer = Buffer()
            request.body!!.writeTo(buffer)
            val json = Json.parseToJsonElement(buffer.readUtf8()).jsonObject
            assertEquals("add", json.getValue("action").jsonPrimitive.content)
            assertEquals("false", json.getValue("saveToDb").jsonPrimitive.content)
            if (json.getValue("link").jsonPrimitive.content == "timeout") throw SocketTimeoutException()

            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(
                    """{"title":"Example","hash":"abc","torrent_size":42,"timestamp":123,
                       "file_stats":[{"id":2,"path":"Episode.mkv","length":42}],
                       "trackers":["https://example.org/announce"]}""".toResponseBody(),
                )
                .build()
        }.build()
        Injekt.addSingleton(mockk<NetworkHelper> { every { client } returns http })

        val info = TorrentUtils.getTorrentInfo("example", "Example")
        assertEquals(42L, info.size)
        assertEquals("Episode.mkv", info.files.single().path)
        assertEquals(
            "magnet:?xt=urn:btih:abc&tr=https%3A%2F%2Fexample.org%2Fannounce&index=2",
            info.files.single().toMagnetURI(),
        )
        assertThrows(DeadTorrentException::class.java) { TorrentUtils.getTorrentInfo("timeout", "Example") }
    }
}
