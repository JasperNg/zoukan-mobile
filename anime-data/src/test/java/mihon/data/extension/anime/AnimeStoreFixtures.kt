package mihon.data.extension.anime

import eu.kanade.tachiyomi.network.NetworkHelper
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import mihon.data.extension.anime.service.AnimeExtensionStoreService
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

internal const val BASE_URL = "https://raw.githubusercontent.com/yuzono/anime-repo/repo"
internal const val LEGACY_URL = "$BASE_URL/index.min.json"
internal const val REPO_URL = "$BASE_URL/repo.json"
internal const val PROTO_URL = "https://github.com/yuzono/anime-repo/raw/repo/index.pb"

// Both snapshots retain the same two entries from Yūzōnō. The Protobuf fixture preserves
// the original wire fields, independent of the Kotlin serializer used by the service.
internal fun fixture(file: String): ByteArray =
    requireNotNull(AnimeExtensionStoreService::class.java.getResourceAsStream("/yuzono/$file")).use { it.readBytes() }

internal fun storeService(vararg responses: Pair<String, ByteArray>): AnimeExtensionStoreService {
    val fixtures = responses.toMap()
    val httpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val bytes = fixtures[request.url.toString()]
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(if (bytes != null) 200 else 404)
            .message(request.url.toString())
            .body((bytes ?: byteArrayOf()).toResponseBody())
            .build()
    }.build()
    val network = mockk<NetworkHelper> { every { client } returns httpClient }
    return AnimeExtensionStoreService(network, Json, ProtoBuf)
}
