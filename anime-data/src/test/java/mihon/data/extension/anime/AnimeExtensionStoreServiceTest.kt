package mihon.data.extension.anime

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import mihon.data.extension.anime.model.NetworkAnimeExtensionStore
import mihon.data.extension.anime.model.NetworkLegacyAnimeExtension
import mihon.data.extension.anime.model.NetworkLegacyAnimeExtensionRepo
import mihon.data.extension.anime.service.storeResult
import mihon.domain.extension.anime.model.AnimeExtensionStoreChangedException
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.zip.GZIPInputStream
import kotlin.coroutines.cancellation.CancellationException

class AnimeExtensionStoreServiceTest {
    private val metadata = Json.decodeFromString<NetworkLegacyAnimeExtensionRepo>(fixture("repo.json").decodeToString())
    private val compressed = fixture("index.pb.gz")
    private val binary = GZIPInputStream(compressed.inputStream()).use { it.readBytes() }

    @Test
    fun `Yuzono legacy array retains quoted source IDs and torrent flags`() = runTest {
        val bytes = fixture("index.min.json")
        val entries = Json.decodeFromString<List<NetworkLegacyAnimeExtension>>(bytes.decodeToString())
        entries.map { it.torrent } shouldBe listOf(0, 1)
        entries.first().sources?.single()?.id shouldBe 8542735178285060053L

        // A legacy-only store has no index_v2 field and can omit shortName.
        val legacy = metadata.copy(indexV2 = null, meta = metadata.meta.copy(shortName = null))
        val service = storeService(
            REPO_URL to Json.encodeToString(legacy).encodeToByteArray(),
            LEGACY_URL to bytes,
        )
        val store = service.fetch(LEGACY_URL).getOrThrow()
        store.indexUrl shouldBe REPO_URL
        store.isLegacy shouldBe true
        store.name shouldBe "Yūzōnō"
        store.badgeLabel shouldBe store.name
        store.signingKey shouldBe metadata.meta.signingKeyFingerprint

        val results = service.getExtensions(store).getOrThrow()
        results.map { it.name } shouldBe listOf("AnimeOnsen", "Stremio")
        results.map { it.isTorrent } shouldBe listOf(false, true)
        results.first().apply {
            versionCode shouldBe 12L
            versionName shouldBe "16.12"
            libVersion shouldBe 16.0
            isNsfw shouldBe false
            sources.single().id shouldBe 8542735178285060053L
            sources.single().baseUrl shouldBe "https://www.animeonsen.xyz"
            apkUrl shouldBe "$BASE_URL/apk/aniyomi-all.animeonsen-v16.12.apk"
            iconUrl shouldBe "$BASE_URL/icon/eu.kanade.tachiyomi.animeextension.all.animeonsen.png"
        }
    }

    @Test
    fun `Yuzono metadata upgrades the legacy URL to a gzipped Protobuf index`() = runTest {
        metadata.indexV2 shouldBe PROTO_URL
        val service = storeService(REPO_URL to fixture("repo.json"), PROTO_URL to compressed)
        val store = service.fetch(LEGACY_URL).getOrThrow()
        store shouldBe service.fetch(PROTO_URL).getOrThrow()
        store.indexUrl shouldBe PROTO_URL
        store.name shouldBe metadata.meta.name
        store.signingKey shouldBe metadata.meta.signingKeyFingerprint
        store.contact.website shouldBe metadata.meta.website
        store.isLegacy shouldBe false
        store.extensionListUrl shouldBe null

        val results = service.getExtensions(store).getOrThrow()
        results.map { it.name } shouldBe listOf("AnimeOnsen", "Stremio")
        results.map { it.isTorrent } shouldBe listOf(false, true)
        results.map { it.sources.single().id } shouldBe listOf(8542735178285060053L, 8425771932667600381L)
        results.first().apkUrl shouldBe "https://cdn.jsdelivr.net/gh/yuzono/anime-repo@repo/apk/aniyomi-all.animeonsen-v16.12.apk"
        results.first().store shouldBe store
    }

    @Test
    fun `raw Protobuf works and a changed signing key cannot reuse a saved store`() = runTest {
        val service = storeService(PROTO_URL to binary)
        val store = service.fetch(PROTO_URL).getOrThrow()
        service.getExtensions(store).getOrThrow().size shouldBe 2
        val saved = store.copy(signingKey = "another key")
        val failure = service.getExtensions(saved).exceptionOrNull().shouldBeInstanceOf<AnimeExtensionStoreChangedException>()
        failure.changed.store shouldBe saved
        failure.changed.servedName shouldBe store.name
    }

    @Test
    fun `JSON and Protobuf can point to separate extension lists`() = runTest {
        val index = ProtoBuf.decodeFromByteArray<NetworkAnimeExtensionStore>(binary)
        val list = requireNotNull(index.extensionList)
        val split = index.copy(extensionList = null, extensionListUrl = "extensions.pb")
        val service = storeService(
            "$BASE_URL/index.json" to Json.encodeToString(split).encodeToByteArray(),
            "$BASE_URL/extensions.pb" to ProtoBuf.encodeToByteArray(list),
            "$BASE_URL/index.pb" to ProtoBuf.encodeToByteArray(split.copy(extensionListUrl = "extensions.json")),
            "$BASE_URL/extensions.json" to Json.encodeToString(list).encodeToByteArray(),
        )
        for (file in listOf("index.json", "index.pb")) {
            val store = service.fetch("$BASE_URL/$file").getOrThrow()
            service.getExtensions(store).getOrThrow().map { it.name } shouldBe listOf("AnimeOnsen", "Stremio")
        }
    }

    @Test
    fun `cyclic redirects and malformed or missing indexes give failed results`() = runTest {
        val loop = metadata.copy(indexV2 = "index.min.json")
        val service = storeService(
            REPO_URL to Json.encodeToString(loop).encodeToByteArray(),
            PROTO_URL to byteArrayOf(10, 10),
        )
        service.fetch(LEGACY_URL).exceptionOrNull().shouldBeInstanceOf<IllegalArgumentException>()
        service.fetch(PROTO_URL).isFailure shouldBe true
        service.fetch("$BASE_URL/missing.json").isFailure shouldBe true
        service.fetch("invalid").isFailure shouldBe true
    }

    @Test
    fun `cancellation propagates to the caller`() {
        assertThrows<CancellationException> {
            storeResult<Unit> { throw CancellationException() }
        }
    }
}
