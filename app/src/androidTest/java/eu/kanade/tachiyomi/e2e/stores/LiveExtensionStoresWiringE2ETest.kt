package eu.kanade.tachiyomi.e2e.stores

import android.util.Log
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import cafe.adriel.voyager.navigator.Navigator
import eu.kanade.domain.anime.extension.interactor.RefreshAnimeExtensionStores
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.extension.interactor.RefreshExtensionStores
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.presentation.more.settings.screen.browse.ExtensionStoresScreen
import eu.kanade.presentation.theme.TachiyomiTheme
import eu.kanade.tachiyomi.App
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import eu.kanade.tachiyomi.anime.ui.browse.AnimeExtensionStoresScreen
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.identityKey
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.okio.decodeFromBufferedSource
import kotlinx.serialization.protobuf.ProtoBuf
import mihon.data.extension.anime.model.NetworkLegacyAnimeExtension
import mihon.data.extension.anime.model.NetworkLegacyAnimeExtensionRepo
import mihon.data.extension.model.NetworkExtensionStore
import mihon.domain.extension.anime.interactor.AddAnimeExtensionStore
import mihon.domain.extension.anime.interactor.GetAnimeExtensionStores
import mihon.domain.extension.anime.interactor.RemoveAnimeExtensionStore
import mihon.domain.extension.interactor.AddExtensionStore
import mihon.domain.extension.interactor.GetExtensionStores
import mihon.domain.extension.interactor.RemoveExtensionStore
import okhttp3.CacheControl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.buffer
import okio.gzip
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.anime.data.AnimeDatabase
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.preference.Preference
import tachiyomi.data.Database
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy

internal const val MANGAFIRE_PACKAGE = "eu.kanade.tachiyomi.extension.all.mangafire"
internal const val ANIMEPAHE_PACKAGE = "eu.kanade.tachiyomi.animeextension.en.animepahe"
internal const val ANIMEPAHE_SOURCE = 9163675745699695675L

@RunWith(AndroidJUnit4::class)
class LiveExtensionStoresWiringE2ETest {
    @get:Rule
    val ui = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<App>()
    private val mangaStores: GetExtensionStores by injectLazy()
    private val animeStores: GetAnimeExtensionStores by injectLazy()
    private val mangaManager: ExtensionManager by injectLazy()
    private val animeManager: AnimeExtensionManager by injectLazy()
    private var startedEmpty = false
    private var verifyUiRemoval = false
    private val resetPreferences = mutableListOf<() -> Unit>()

    @Before
    fun checkFreshInstall() = runBlocking {
        Injekt.get<BasePreferences>().shownOnboardingFlow.set(true)
        // Never clear stores to manufacture the initial condition or delete a pre-existing store.
        assertEmptyStores()
        // The managers can set language filters and update counts during their first refresh.
        val manga = Injekt.get<SourcePreferences>()
        val anime = Injekt.get<AnimeSourcePreferences>()
        remember(manga.enabledLanguages)
        remember(manga.extensionUpdatesCount)
        remember(anime.enabledLanguages())
        remember(anime.animeExtensionUpdatesCount())
        startedEmpty = true
    }

    private fun <T> remember(preference: Preference<T>) {
        val wasSet = preference.isSet()
        val value = preference.get()
        resetPreferences += { if (wasSet) preference.set(value) else preference.delete() }
    }

    @After
    fun removeTestStores() = runBlocking {
        if (!startedEmpty) return@runBlocking
        try {
            if (verifyUiRemoval) {
                val mangaUrls = mangaStores.get().map { it.indexUrl }
                for (url in mangaUrls.asReversed()) {
                    deleteStore("manga", url)
                    // Let each delete's asynchronous refresh finish before deleting the next store.
                    withTimeout(UI_TIMEOUT) {
                        mangaManager.availableExtensionsFlow.first { list -> list.none { it.store.indexUrl == url } }
                    }
                }
                for (store in animeStores.get()) {
                    deleteStore("anime", store.indexUrl)
                    withTimeout(UI_TIMEOUT) { animeManager.availableExtensionsFlow.first { it.isEmpty() } }
                }
                assertEmptyStores()
            }
        } finally {
            // An assertion, network error or broken dialog must not pollute subsequent tests.
            try {
                mangaStores.get().forEach { Injekt.get<RemoveExtensionStore>()(it.indexUrl) }
                animeStores.get().forEach { Injekt.get<RemoveAnimeExtensionStore>()(it.indexUrl) }
                mangaManager.findAvailableExtensions()
                animeManager.findAvailableExtensions()
                assertEmptyStores()
                withTimeout(UI_TIMEOUT) { mangaManager.availableExtensionsFlow.first { it.isEmpty() } }
                assertTrue(animeManager.availableExtensionsFlow.value.isEmpty())
            } finally {
                resetPreferences.forEach { it() }
            }
        }
    }

    private suspend fun assertEmptyStores() {
        assertEquals("Manga stores", 0, mangaStores.get().size)
        assertEquals("Anime stores", 0, animeStores.get().size)
        assertEquals(0L, Injekt.get<Database>().extension_storeQueries.getCount().executeAsOne())
        assertEquals(0L, Injekt.get<AnimeDatabase>().anime_extension_storeQueries.getCount().executeAsOne())
    }

    @Test
    fun keiyoushiAndMojuruPublishDistinctMangaExtensions() = runBlocking {
        ui.setContent { TachiyomiTheme { Navigator(ExtensionStoresScreen()) } }
        awaitNode(hasTestTag("manga_extension_stores"))
        ui.onNodeWithTag("manga_extension_stores_refresh_button").assertIsEnabled()

        Injekt.get<AddExtensionStore>()(KEIYOUSHI).getOrThrow()
        val first = refreshManga(setOf(KEIYOUSHI))
        assertMangaStore(KEIYOUSHI, first, minimum = 101)
        val firstKeys = first.mapTo(mutableSetOf()) { it.identityKey }

        // The screen model calls AddExtensionStore and refreshes ExtensionManager before dismissing.
        ui.onNodeWithTag("manga_extension_stores_add_button").performClick()
        ui.onNodeWithTag("manga_extension_store_url_input").performTextInput(MOJURU)
        ui.onNodeWithTag("manga_extension_store_confirm_button").assertIsEnabled().performClick()
        awaitNode(hasTestTag("manga_extension_store_confirm_button"), count = 0)

        val combined = refreshManga(setOf(KEIYOUSHI, MOJURU))
        val byStore = combined.groupBy { it.store.indexUrl }
        val keiyoushi = byStore.getValue(KEIYOUSHI)
        val mojuru = byStore.getValue(MOJURU)
        assertMangaStore(MOJURU, mojuru)
        assertVisibleStore("manga", KEIYOUSHI, keiyoushi.first().store.name)
        assertEquals(2, mangaStores.get().map { it.signingKey }.distinct().size)
        assertEquals(combined.size, combined.distinctBy { it.identityKey }.size)
        assertEquals(combined.size, combined.distinctBy { it.pkgName }.size)
        val remainingKeys = keiyoushi.mapTo(mutableSetOf()) { it.identityKey }
        assertTrue("Keiyoushi lost entries after adding Mojuru", remainingKeys.containsAll(firstKeys))
        assertTrue(animeStores.get().isEmpty())
        verifyUiRemoval = true
    }

    @Test
    fun yuzonoLegacyIndexPublishesAnimeSources() = runBlocking {
        ui.setContent { TachiyomiTheme { Navigator(AnimeExtensionStoresScreen()) } }
        awaitNode(hasTestTag("anime_extension_stores"))
        ui.onNodeWithTag("anime_extension_stores_refresh_button").assertIsEnabled()

        // The app resolves index.min.json through repo.json and may persist its index_v2 redirect.
        // Fetch the requested JSON itself too, so a dead array cannot pass via a working redirect.
        val json = Injekt.get<Json>()
        val legacy = liveIndex(YUZONO).use {
            json.decodeFromBufferedSource<List<NetworkLegacyAnimeExtension>>(it.body.source())
        }
        val byPackage = legacy.associateBy { it.pkg }
        assertTrue("Yuzono JSON had ${byPackage.size} packages", byPackage.size > 50)
        val repoUrl = YUZONO.replace("index.min.json", "repo.json")
        val repo = liveIndex(repoUrl).use {
            json.decodeFromBufferedSource<NetworkLegacyAnimeExtensionRepo>(it.body.source())
        }
        Injekt.get<AddAnimeExtensionStore>()(YUZONO).getOrThrow()
        Injekt.get<RefreshAnimeExtensionStores>()()
        val store = animeStores.get().single()
        assertEquals(repo.indexV2?.let { repoUrl.toHttpUrl().resolve(it).toString() } ?: repoUrl, store.indexUrl)
        assertEquals(repo.meta.signingKeyFingerprint, store.signingKey)
        val row = Injekt.get<AnimeDatabase>().anime_extension_storeQueries.get(store.indexUrl).executeAsOne()
        assertEquals(store.name, row.name)
        assertEquals(store.signingKey, row.signing_key)
        assertStoreMetadata(row.name, row.signing_key)
        assertVisibleStore("anime", store.indexUrl, store.name)

        val available = animeManager.availableExtensionsFlow.value
        assertTrue("Anime manager returned ${available.size} entries", available.size > 50)
        assertEquals(available.size, available.distinctBy { it.pkgName }.size)
        val animePahe = available.single { it.pkgName == ANIMEPAHE_PACKAGE }
        val legacyPahe = byPackage.getValue(ANIMEPAHE_PACKAGE)
        assertTrue(legacyPahe.sources.orEmpty().any { it.id == ANIMEPAHE_SOURCE && it.name == "AnimePahe" })
        assertTrue(animePahe.sources.any { it.id == ANIMEPAHE_SOURCE && it.name == "AnimePahe" })
        assertTrue(animePahe.apkUrl.endsWith("/${legacyPahe.apk}"))
        assertPackageAndApk(animePahe.pkgName, animePahe.apkUrl)
        val matching = available.count { entry ->
            val expected = byPackage[entry.pkgName] ?: return@count false
            entry.apkUrl.endsWith("/${expected.apk}") &&
                entry.sources.map { it.id }.toSet() == expected.sources.orEmpty().map { it.id }.toSet()
        }
        assertTrue("Only $matching anime packages matched live JSON source IDs and APKs", matching > 50)
        Log.i(
            TAG,
            "${store.name} signingKey=${store.signingKey} published=${byPackage.size} " +
                "available=${available.size} matched=$matching sources=${available.sumOf { it.sources.size }}",
        )
        available.forEach { extension ->
            assertEquals(store, extension.store)
            assertPackageAndApk(extension.pkgName, extension.apkUrl)
            assertTrue("Missing sources for ${extension.pkgName}", extension.sources.isNotEmpty())
            assertTrue("Invalid source ID for ${extension.pkgName}", extension.sources.all { it.id > 0 })
        }
        assertTrue(mangaStores.get().isEmpty())

        // The duplicate check uses the persisted URL, even when it differs from the supplied URL.
        ui.onNodeWithTag("anime_extension_stores_add_button").performClick()
        ui.onNodeWithTag("anime_extension_store_url_input").performTextInput(store.indexUrl)
        ui.onNodeWithTag("anime_extension_store_url_input").assertTextContains(store.indexUrl)
        ui.onNodeWithTag("anime_extension_store_confirm_button").assertIsNotEnabled()
        ui.onNodeWithText(app.stringResource(MR.strings.action_cancel)).performClick()
        verifyUiRemoval = true
    }

    private suspend fun refreshManga(urls: Set<String>): List<Extension.Available> {
        val changed = Injekt.get<RefreshExtensionStores>()()
        assertTrue("Changed signing keys: $changed", changed.isEmpty())
        assertEquals(urls, mangaStores.get().map { it.indexUrl }.toSet())
        mangaManager.findAvailableExtensions()
        // The manager publishes its filtered map lazily. Reading .value alone can return the old list.
        return withTimeout(UI_TIMEOUT) {
            mangaManager.availableExtensionsFlow.first { list -> list.map { it.store.indexUrl }.toSet() == urls }
        }
    }

    private suspend fun assertMangaStore(url: String, extensions: List<Extension.Available>, minimum: Int? = null) {
        val row = Injekt.get<Database>().extension_storeQueries.get(url).executeAsOne()
        assertFalse(row.is_legacy)
        assertStoreMetadata(row.name, row.signing_key)
        val index = liveProtobuf<NetworkExtensionStore>(url)
        assertEquals(index.name, row.name)
        assertEquals(index.signingKey, row.signing_key)
        assertVisibleStore("manga", url, row.name)
        val list = index.extensionList
            ?: liveProtobuf<NetworkExtensionStore.ExtensionList>(checkNotNull(index.extensionListUrl))
        val published = list.extensions.associate { it.packageName to it.resources.apkUrl }
        if (url == KEIYOUSHI) {
            val mangaFire = extensions.single { it.pkgName == MANGAFIRE_PACKAGE }
            assertEquals(published.getValue(MANGAFIRE_PACKAGE), mangaFire.apkUrl)
            assertTrue(mangaFire.sources.any { it.name == "MangaFire" && it.id > 0 })
            assertPackageAndApk(mangaFire.pkgName, mangaFire.apkUrl)
        }
        val matching = extensions.count { published[it.pkgName] == it.apkUrl }
        val required = minimum ?: published.size.coerceAtLeast(1)
        assertTrue("$matching package and APK pairs matched $url, expected at least $required", matching >= required)
        Log.i(
            TAG,
            "${row.name} signingKey=${row.signing_key} published=${published.size} " +
                "available=${extensions.size} matched=$matching sources=${extensions.sumOf { it.sources.size }}",
        )
        extensions.forEach {
            assertEquals(url, it.store.indexUrl)
            assertEquals(row.signing_key, it.signatureHash)
            assertEquals(row.name, it.storeName)
            assertPackageAndApk(it.pkgName, it.apkUrl)
        }
    }

    private suspend inline fun <reified T> liveProtobuf(url: String) = liveIndex(url).use { response ->
        val body = response.body.source()
        val source = if (body.peek().readShort().toInt() == 0x1f8b) body.gzip().buffer() else body
        ProtoBuf.decodeFromByteArray<T>(source.readByteArray())
    }

    private suspend fun liveIndex(url: String) = Injekt.get<NetworkHelper>().client
        .newCall(GET(url, cache = CacheControl.FORCE_NETWORK))
        .awaitSuccess()

    private fun assertStoreMetadata(name: String, key: String) {
        assertTrue("Empty store name", name.isNotBlank())
        assertTrue("Invalid signing fingerprint for $name", key.matches(Regex("[0-9a-fA-F]{64}")))
    }

    private fun assertPackageAndApk(pkg: String, apk: String) {
        assertTrue("Invalid package: $pkg", PACKAGE_NAME.matches(pkg))
        val url = apk.toHttpUrl()
        assertTrue("Invalid APK URL for $pkg: $apk", url.isHttps && url.encodedPath.endsWith(".apk"))
    }

    private fun storeItem(domain: String, url: String) = hasTestTag("${domain}_extension_store_item") and
        hasAnyDescendant(hasTestTag("${domain}_extension_store_url") and hasText(url))

    private fun assertVisibleStore(domain: String, url: String, name: String) {
        val item = storeItem(domain, url) and hasAnyDescendant(hasText(name))
        awaitNode(item)
        ui.onNode(item, useUnmergedTree = true).assertIsDisplayed()
    }

    private fun deleteStore(domain: String, url: String) {
        val item = storeItem(domain, url)
        val button = hasTestTag("${domain}_extension_store_delete_button") and hasAnyAncestor(item)
        ui.onNode(button, useUnmergedTree = true).assertIsEnabled().performClick()
        ui.onNodeWithTag("${domain}_extension_store_confirm_delete_button").assertIsEnabled().performClick()
        awaitNode(item, count = 0)
    }

    private fun awaitNode(matcher: SemanticsMatcher, count: Int = 1) {
        ui.waitUntil(conditionDescription = "Expected $count nodes for $matcher", timeoutMillis = UI_TIMEOUT) {
            ui.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().size == count
        }
    }

    private companion object {
        const val TAG = "ZoukanStoresE2E"
        const val KEIYOUSHI = "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.pb"
        const val MOJURU = "https://raw.githubusercontent.com/mojuru/cursed-manga-repo/repo/index.pb"
        const val YUZONO = "https://raw.githubusercontent.com/yuzono/anime-repo/repo/index.min.json"
        const val UI_TIMEOUT = 60_000L
        val PACKAGE_NAME = Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+""")
    }
}
