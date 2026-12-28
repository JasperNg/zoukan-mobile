package mihon.data.extension.anime.service

import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.okio.decodeFromBufferedSource
import kotlinx.serialization.protobuf.ProtoBuf
import mihon.data.extension.anime.model.BaseNetworkAnimeExtensionStore
import mihon.data.extension.anime.model.NetworkAnimeExtensionStore
import mihon.data.extension.anime.model.NetworkLegacyAnimeExtension
import mihon.data.extension.anime.model.NetworkLegacyAnimeExtensionRepo
import mihon.data.extension.anime.model.toAvailableExtensions
import mihon.domain.extension.anime.model.AnimeExtensionStore
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.BufferedSource
import okio.ByteString.Companion.decodeHex
import okio.buffer
import okio.gzip
import tachiyomi.core.common.util.lang.withIOContext
import kotlin.coroutines.cancellation.CancellationException

class AnimeExtensionStoreService(
    private val network: NetworkHelper,
    json: Json,
    private val protoBuf: ProtoBuf,
) {
    private val json = Json(json) { ignoreUnknownKeys = true }

    suspend fun fetch(indexUrl: String): Result<AnimeExtensionStore> = storeResult {
        resolveStore(indexUrl.toHttpUrl())
    }

    private suspend fun resolveStore(indexUrl: HttpUrl): AnimeExtensionStore {
        var url = indexUrl
        val visited = mutableSetOf<HttpUrl>()
        while (true) {
            // The legacy array has no store identity. Its sibling repo.json provides the signing key
            // and may advertise a new index, as Yūzōnō does.
            if (url.pathSegments.last() == LEGACY_INDEX) url = url.sibling("repo.json")
            require(visited.size < MAX_INDEX_REQUESTS && visited.add(url)) { "Invalid anime store redirect chain" }

            val store = read(url) { source -> decodeStore(source, url) }
            val redirect = (store as? NetworkLegacyAnimeExtensionRepo)?.indexV2
            if (redirect.isNullOrBlank()) return store.toExtensionStore(url.toString())
            url = requireNotNull(url.resolve(redirect)) { "Invalid index_v2 URL" }
        }
    }

    suspend fun getExtensions(store: AnimeExtensionStore): Result<List<AnimeExtension.Available>> = storeResult {
        val indexUrl = store.indexUrl.toHttpUrl()
        val listUrl = store.extensionListUrl
        when {
            store.isLegacy -> {
                val url = indexUrl.sibling(LEGACY_INDEX)
                val baseUrl = requireNotNull(url.resolve(".")).toString().removeSuffix("/")
                read(url) { source ->
                    json.decodeFromBufferedSource<List<NetworkLegacyAnimeExtension>>(source)
                        .map { it.toAvailableExtension(store, baseUrl) }
                }
            }
            !listUrl.isNullOrBlank() -> {
                val url = requireNotNull(indexUrl.resolve(listUrl)) { "Invalid extension list URL" }
                read(url) { source -> decode<NetworkAnimeExtensionStore.ExtensionList>(source, url) }
                    .toAvailableExtensions(store)
            }
            else -> {
                val index = read(indexUrl) { source -> decode<NetworkAnimeExtensionStore>(source, indexUrl) }
                store.checkSigningKey(index.signingKey, index.name)
                requireNotNull(index.extensionList) { "Missing extension list in anime index" }
                    .toAvailableExtensions(store)
            }
        }
    }

    private suspend fun <T> read(url: HttpUrl, decode: (BufferedSource) -> T): T = withIOContext {
        network.client.newCall(GET(url)).awaitSuccess().use { response ->
            val body = response.body.source()
            val source = if (body.rangeEquals(0, GZIP_HEADER)) body.gzip().buffer() else body
            source.use(decode)
        }
    }

    private fun decodeStore(source: BufferedSource, url: HttpUrl): BaseNetworkAnimeExtensionStore {
        if (source.isJson(url)) {
            try {
                return source.peek().use { json.decodeFromBufferedSource<NetworkLegacyAnimeExtensionRepo>(it) }
            } catch (_: SerializationException) {
                // V2 indexes can also be encoded as JSON.
            }
        }
        return decode<NetworkAnimeExtensionStore>(source, url)
    }

    private inline fun <reified T> decode(source: BufferedSource, url: HttpUrl): T =
        if (source.isJson(url)) {
            json.decodeFromBufferedSource<T>(source)
        } else {
            protoBuf.decodeFromByteArray<T>(source.readByteArray())
        }

    // The first Protobuf field often starts with 0x0a. Never consume it as JSON whitespace.
    private fun BufferedSource.isJson(url: HttpUrl): Boolean =
        url.encodedPath.endsWith(".json") || (request(1) && buffer[0] == '{'.code.toByte())

    private fun HttpUrl.sibling(name: String): HttpUrl = newBuilder()
        .setPathSegment(pathSegments.lastIndex, name)
        .build()

    private companion object {
        const val LEGACY_INDEX = "index.min.json"
        const val MAX_INDEX_REQUESTS = 5
        val GZIP_HEADER = "1f8b".decodeHex()
    }
}

internal inline fun <T> storeResult(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}
