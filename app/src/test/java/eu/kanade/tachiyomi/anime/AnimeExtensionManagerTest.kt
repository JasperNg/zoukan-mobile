package eu.kanade.tachiyomi.anime

import eu.kanade.domain.anime.extension.interactor.GetAnimeExtensionLanguages
import eu.kanade.domain.anime.extension.interactor.GetAnimeExtensionsByType
import eu.kanade.domain.anime.extension.interactor.RefreshAnimeExtensionStores
import eu.kanade.domain.anime.extension.interactor.TrustAnimeExtension
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionInstaller
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionLoader
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import eu.kanade.tachiyomi.network.NetworkHelper
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import mihon.data.extension.anime.model.NetworkLegacyAnimeExtensionRepo
import mihon.data.extension.anime.repository.AnimeExtensionStoreRepositoryImpl
import mihon.data.extension.anime.service.AnimeExtensionStoreService
import mihon.domain.extension.anime.interactor.UpdateAnimeExtensionStores
import mihon.domain.extension.anime.model.AnimeExtensionStore
import mihon.domain.extension.anime.model.NO_SIGNING_KEY
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Test
import tachiyomi.anime.data.AnimeDatabaseHandler
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.core.common.preference.Preference
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue

class AnimeExtensionManagerTest {
    @Test
    fun `refresh loads both Yuzono formats through the repository without collapsing matching packages`() = runTest {
        val fixtures = sequenceOf("../anime-data", "anime-data")
            .map { File(it, "src/test/resources/yuzono") }.first { it.isDirectory }
        val repo = Json.decodeFromString<NetworkLegacyAnimeExtensionRepo>(fixtures.resolve("repo.json").readText())
        val legacyOnly = Json.encodeToString(repo.copy(indexV2 = null)).encodeToByteArray()
        val responses = mapOf(
            REPO_URL to legacyOnly,
            LEGACY_URL to fixtures.resolve("index.min.json").readBytes(),
            PROTO_URL to fixtures.resolve("index.pb.gz").readBytes(),
        )
        val requests = ConcurrentLinkedQueue<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request.url.toString())
            val bytes = responses[request.url.toString()]
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if (bytes != null) 200 else 404)
                .message("offline snapshot")
                .body((bytes ?: byteArrayOf()).toResponseBody())
                .build()
        }.build()
        val network = mockk<NetworkHelper> { every { client } returns http }
        val service = AnimeExtensionStoreService(network, Json, ProtoBuf)
        val legacy = service.fetch(LEGACY_URL).getOrThrow()
        val binary = service.fetch(PROTO_URL).getOrThrow()
        legacy.isLegacy shouldBe true
        binary.isLegacy shouldBe false
        requests.clear()
        val broken = binary.copy(indexUrl = "https://example.invalid/index.pb")
        val stores = listOf(legacy, broken, binary)
        val handler = mockk<AnimeDatabaseHandler> {
            coEvery { awaitList<AnimeExtensionStore>(any(), any()) } returns stores
            every { subscribeToList<AnimeExtensionStore>(any()) } returns flowOf(stores)
            coEvery { await<Unit>(true, any()) } returns Unit
        }
        val repository = AnimeExtensionStoreRepositoryImpl(service, handler)
        val preferences = mockk<AnimeSourcePreferences> {
            every { enabledLanguages() } returns pref(setOf("all"))
            every { trustedExtensions() } returns pref(emptySet())
            every { showNsfwSource() } returns pref(true)
            every { animeExtensionUpdatesCount() } returns pref(0)
        }
        val loader = mockk<AnimeExtensionLoader> { coEvery { loadExtensions() } returns emptyList() }
        val installer = mockk<AnimeExtensionInstaller> { every { packageChanges() } returns emptyFlow() }
        val manager = AnimeExtensionManager(
            loader,
            installer,
            repository,
            preferences,
            TrustAnimeExtension(repository, preferences),
            backgroundScope,
        )
        manager.isInitialized.first { it }
        requests.isEmpty() shouldBe true

        RefreshAnimeExtensionStores(UpdateAnimeExtensionStores(repository), manager)()
        requests.count { it == REPO_URL } shouldBe 1
        requests.count { it == LEGACY_URL } shouldBe 1
        requests.count { it == PROTO_URL } shouldBe 2
        requests.count { it == broken.indexUrl } shouldBe 2
        val available = manager.availableExtensionsFlow.value
        available.map { it.store } shouldBe listOf(legacy, legacy, binary, binary)
        available.map { it.name } shouldBe listOf("AnimeOnsen", "Stremio", "AnimeOnsen", "Stremio")
        available.map { it.isTorrent } shouldBe listOf(false, true, false, true)
        manager.getSourceData(8542735178285060053L)?.name shouldBe "AnimeOnsen"
        GetAnimeExtensionLanguages(preferences, manager).subscribe().first() shouldBe listOf("all")
        GetAnimeExtensionsByType(preferences, manager).subscribe().first().available.size shouldBe 4

        coEvery { handler.awaitList<AnimeExtensionStore>(any(), any()) } returns emptyList()
        manager.findAvailableExtensions()
        manager.availableExtensionsFlow.value shouldBe emptyList()
        manager.getSourceData(8542735178285060053L) shouldBe null
    }

    @Test
    fun `store trust follows its signer and manual trust is restricted to a specific version and package`() {
        val approved = InMemoryPreference("trusted", null, emptySet<String>())
        val preferences = mockk<AnimeSourcePreferences> { every { trustedExtensions() } returns approved }
        val trust = TrustAnimeExtension(mockk(), preferences)
        val store = AnimeExtensionStore(
            PROTO_URL,
            "Example",
            "",
            "ABCD",
            AnimeExtensionStore.Contact("https://example.org", null),
            false,
            null,
        )
        val pkg = "example.test"
        trust.isTrusted(pkg, 2, emptyList(), listOf(store)) shouldBe false
        trust.isTrusted(pkg, 2, listOf("abcd", "rotated"), listOf(store)) shouldBe true
        trust.isTrusted(pkg, 2, listOf("abcd"), listOf(store.copy(signingKey = NO_SIGNING_KEY))) shouldBe false
        trust.trust(pkg, 2, "abcd")
        trust.isTrusted(pkg, 2, listOf("abcd"), emptyList()) shouldBe true
        trust.isTrusted(pkg, 2, listOf("other"), emptyList()) shouldBe false
        trust.isTrusted("different", 2, listOf("abcd"), emptyList()) shouldBe false
        trust.isTrusted(pkg, 3, listOf("abcd"), emptyList()) shouldBe false
        trust.trust(pkg, 3, "abcd")
        trust.isTrusted(pkg, 2, listOf("abcd"), emptyList()) shouldBe false
        trust.revokeAll()
        trust.isTrusted(pkg, 3, listOf("abcd"), emptyList()) shouldBe false
    }

    private fun <T> pref(value: T): Preference<T> = object : Preference<T> by InMemoryPreference("key", value, value) {
        override fun changes() = flowOf(get())
    }

    private companion object {
        const val BASE_URL = "https://raw.githubusercontent.com/yuzono/anime-repo/repo"
        const val LEGACY_URL = "$BASE_URL/index.min.json"
        const val REPO_URL = "$BASE_URL/repo.json"
        const val PROTO_URL = "https://github.com/yuzono/anime-repo/raw/repo/index.pb"
    }
}
