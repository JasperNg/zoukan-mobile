package eu.kanade.tachiyomi.e2e.installer

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.Navigator
import eu.kanade.domain.anime.extension.interactor.TrustAnimeExtension
import eu.kanade.domain.extension.interactor.TrustExtension
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.anime.di.AnimeDatabaseDriver
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionLoader
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import eu.kanade.tachiyomi.anime.source.AndroidAnimeSourceManager
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.anime.ui.browse.BrowseAnimeSourceScreen
import eu.kanade.tachiyomi.anime.ui.detail.AnimeScreen
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.e2e.player.PlayerDeviceFixture
import eu.kanade.tachiyomi.e2e.stores.ANIMEPAHE_PACKAGE
import eu.kanade.tachiyomi.e2e.stores.ANIMEPAHE_SOURCE
import eu.kanade.tachiyomi.e2e.stores.MANGAFIRE_PACKAGE
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.util.ExtensionInstallReceiver
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.interceptor.WebViewInterceptor
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.browse.source.browse.BrowseSourceScreen
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import eu.kanade.tachiyomi.util.system.isDebugBuildType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.okio.decodeFromBufferedSource
import mihon.data.extension.anime.model.NetworkLegacyAnimeExtension
import mihon.domain.extension.anime.interactor.AddAnimeExtensionStore
import mihon.domain.extension.anime.interactor.GetAnimeExtensionStores
import mihon.domain.extension.anime.interactor.RemoveAnimeExtensionStore
import mihon.domain.extension.interactor.AddExtensionStore
import mihon.domain.extension.interactor.GetExtensionStores
import mihon.domain.extension.interactor.RemoveExtensionStore
import okhttp3.CacheControl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.anime.data.AnimeDatabase
import tachiyomi.anime.domain.episode.interactor.GetEpisodesByAnimeId
import tachiyomi.anime.domain.source.model.StubSource
import tachiyomi.anime.domain.source.repository.StubSourceRepository
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.data.Database
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.library.model.LibraryDisplayMode
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.interactor.GetRemoteManga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.util.concurrent.atomic.AtomicBoolean
import tachiyomi.anime.domain.manga.repository.MangaRepository as AnimeRepository

@RunWith(AndroidJUnit4::class)
internal class ExtensionInstallerLifecycleE2ETest : PlayerDeviceFixture() {
    private val manga: ExtensionManager by injectLazy()
    private val anime: AnimeExtensionManager by injectLazy()
    private val sources: SourceManager by injectLazy()
    private val animeSources: AnimeSourceManager by injectLazy()
    private val mangaPrefs: SourcePreferences by injectLazy()
    private val animePrefs: AnimeSourcePreferences by injectLazy()
    private var navigator: Navigator? = null

    @Before
    fun preserveExtensionState() {
        remember(mangaPrefs.extensionUpdatesCount)
        remember(mangaPrefs.enabledLanguages)
        remember(animePrefs.animeExtensionUpdatesCount())
        remember(animePrefs.enabledLanguages())
        runBlocking {
            withTimeout(LOCAL_TIMEOUT) {
                manga.isInitialized.first { it }
                anime.isInitialized.first { it }
                sources.isInitialized.first { it }
                animeSources.isInitialized.first { it }
            }
        }

        // Trusting a previously unknown APK also writes its source stub. Wait for the app-scoped
        // package observer to see restored preferences before cleaning up that row and counters.
        val initialAnime = anime.installedExtensionsFlow.value.any { it.pkgName == ANIMEPAHE_PACKAGE }
        val stubs = Injekt.get<StubSourceRepository>()
        val original = runBlocking { stubs.getStubSource(ANIMEPAHE_SOURCE) }
        onCleanup {
            withTimeout(LOCAL_TIMEOUT) {
                anime.installedExtensionsFlow.first { list ->
                    list.any { it.pkgName == ANIMEPAHE_PACKAGE } == initialAnime
                }
                animeSources.catalogueSources.first { list -> list.any { it.id == ANIMEPAHE_SOURCE } == initialAnime }
            }
            if (!initialAnime) {
                // remember() skips writes if its in-memory stub already matches. Restore the cache
                // with the row so the next trust operation can persist the source again.
                val field = AndroidAnimeSourceManager::class.java.getDeclaredField("stubs")
                field.isAccessible = true

                @Suppress("UNCHECKED_CAST")
                val cache = field.get(animeSources) as MutableMap<Long, StubSource>
                if (original == null) {
                    Injekt.get<AnimeDatabaseDriver>().driver.execute(null, "DELETE FROM sources WHERE _id = ?", 1) {
                        bindLong(0, ANIMEPAHE_SOURCE)
                    }
                    cache.remove(ANIMEPAHE_SOURCE)
                    assertNull(stubs.getStubSource(ANIMEPAHE_SOURCE))
                } else {
                    stubs.upsertStubSource(original.id, original.lang, original.name)
                    cache[original.id] = original
                }
            }
        }
        remember(mangaPrefs.trustedExtensions)
        remember(animePrefs.trustedExtensions())
    }

    @After
    fun closeCatalogueScreens() {
        navigator?.let {
            compose.runOnUiThread { it.popUntilRoot() }
            tag("nav_library")
        }
    }

    @Test
    fun extensionDownloadAndPackageInstallerSessionStagingWorkForMangaFireAndAnimePahe() = runBlocking(Dispatchers.IO) {
        preserveStores(refresh = true)
        setForTest(mangaPrefs.disabledRepos, mangaPrefs.disabledRepos.get() - KEIYOUSHI)
        Injekt.get<AddExtensionStore>()(KEIYOUSHI).getOrThrow()
        // Adding the JSON URL can follow repo.json to a different host. Check the published
        // legacy entry against the manager's final URL and version as well.
        val legacy = Injekt.get<NetworkHelper>().client.newCall(GET(YUZONO, cache = CacheControl.FORCE_NETWORK))
            .awaitSuccess().use { response ->
                Injekt.get<Json>().decodeFromBufferedSource<List<NetworkLegacyAnimeExtension>>(response.body.source())
                    .single { it.pkg == ANIMEPAHE_PACKAGE }
            }
        Injekt.get<AddAnimeExtensionStore>()(YUZONO).getOrThrow()
        manga.findAvailableExtensions()
        anime.findAvailableExtensions()
        // The manga flow is shared lazily.
        val fire = withTimeout(NETWORK_TIMEOUT) {
            manga.availableExtensionsFlow.first { list ->
                list.any { it.pkgName == MANGAFIRE_PACKAGE && it.store.indexUrl == KEIYOUSHI }
            }.single { it.pkgName == MANGAFIRE_PACKAGE && it.store.indexUrl == KEIYOUSHI }
        }
        val pahe = anime.availableExtensionsFlow.value.single {
            it.pkgName == ANIMEPAHE_PACKAGE && it.apkUrl.endsWith("/${legacy.apk}")
        }
        assertEquals(legacy.code, pahe.versionCode)
        assertTrue(fire.sources.any { it.name == "MangaFire" && it.id == MANGAFIRE_SOURCE })
        assertTrue(pahe.sources.any { it.name == "AnimePahe" && it.id == ANIMEPAHE_SOURCE })
        context.downloadAndStage(fire.pkgName, fire.versionCode, fire.apkUrl, fire.store.signingKey)
        context.downloadAndStage(pahe.pkgName, pahe.versionCode, pahe.apkUrl, pahe.store.signingKey)
    }

    @Test
    fun untrustAndRetrustLifecycleBlocksThenRestoresMangaFireAndAnimePahe() = runBlocking(Dispatchers.IO) {
        val fire = requireMangaFire()
        val pahe = requireAnimePahe()
        val pkg = checkNotNull(
            Injekt.get<AnimeExtensionLoader>().getAnimeExtensionPackageInfoFromPkgName(context, pahe.pkgName),
        )
        val signers = pkg.fingerprints()
        val paheSigner = signers.last()
        val trustManga = Injekt.get<TrustExtension>()
        val trustAnime = Injekt.get<TrustAnimeExtension>()
        val fireKey = "${fire.pkgName}:${fire.versionCode}:${fire.signatureHash}"
        val paheKey = "${pahe.pkgName}:${pahe.versionCode}:$paheSigner"
        trustManga.trust(fire.pkgName, fire.versionCode, fire.signatureHash)
        trustAnime.trust(pahe.pkgName, pahe.versionCode, paheSigner)
        assertTrue(fireKey in mangaPrefs.trustedExtensions.get())
        assertTrue(paheKey in animePrefs.trustedExtensions().get())

        // An installed store also confers trust. Temporarily remove only matching signers.
        preserveStores(refresh = false)
        Injekt.get<GetExtensionStores>().get().filter { it.signingKey == fire.signatureHash }.forEach {
            Injekt.get<RemoveExtensionStore>()(it.indexUrl)
        }
        Injekt.get<GetAnimeExtensionStores>().get().filter { store ->
            signers.any { it.equals(store.signingKey, ignoreCase = true) }
        }.forEach { Injekt.get<RemoveAnimeExtensionStore>()(it.indexUrl) }
        mangaPrefs.trustedExtensions.set(mangaPrefs.trustedExtensions.get() - fireKey)
        animePrefs.trustedExtensions().set(animePrefs.trustedExtensions().get() - paheKey)
        assertFalse(fireKey in mangaPrefs.trustedExtensions.get())
        assertFalse(trustAnime.isTrusted(pkg, signers))

        revokeMangaFire(fire)
        val blockedManga = withTimeout(LOCAL_TIMEOUT) {
            manga.untrustedExtensionsFlow.first { list -> list.any { it.pkgName == fire.pkgName } }
                .single { it.pkgName == fire.pkgName }
        }
        val blockedAnime = withTimeout(LOCAL_TIMEOUT) {
            anime.untrustedExtensionsFlow.first { list -> list.any { it.pkgName == pahe.pkgName } }
                .single { it.pkgName == pahe.pkgName }
        }
        assertEquals(fire.signatureHash, blockedManga.signatureHash)
        assertEquals(paheSigner, blockedAnime.signatureHash)
        withTimeout(LOCAL_TIMEOUT) {
            manga.installedExtensionsFlow.first { list -> list.none { it.pkgName == fire.pkgName } }
            anime.installedExtensionsFlow.first { list -> list.none { it.pkgName == pahe.pkgName } }
            sources.sources.first { list -> list.none { it.id == MANGAFIRE_SOURCE } }
            animeSources.catalogueSources.first { list -> list.none { it.id == ANIMEPAHE_SOURCE } }
        }
        assertNull(manga.getExtensionPackage(MANGAFIRE_SOURCE))
        assertNull(anime.getExtensionPackage(ANIMEPAHE_SOURCE))
        assertNull(sources.get(MANGAFIRE_SOURCE))
        assertNull(animeSources.get(ANIMEPAHE_SOURCE))

        manga.trust(blockedManga)
        anime.trust(blockedAnime)
        assertTrue(fireKey in mangaPrefs.trustedExtensions.get())
        assertTrue(paheKey in animePrefs.trustedExtensions().get())
        assertTrue(trustAnime.isTrusted(pkg, signers))
        withTimeout(LOCAL_TIMEOUT) {
            manga.untrustedExtensionsFlow.first { list -> list.none { it.pkgName == fire.pkgName } }
            anime.untrustedExtensionsFlow.first { list -> list.none { it.pkgName == pahe.pkgName } }
        }
        assertEquals(fire.versionCode, requireMangaFire().versionCode)
        assertEquals(pahe.versionCode, requireAnimePahe().versionCode)
    }

    private fun revokeMangaFire(installed: Extension.Installed) {
        val revoked = Extension.Untrusted(
            installed.name,
            installed.pkgName,
            installed.versionName,
            installed.versionCode,
            installed.libVersion,
            installed.signatureHash,
        )
        // If an assertion fails after the callback, restore the registered APK before resetting preferences.
        onCleanup { manga.trust(revoked) }
        if (!isDebugBuildType) {
            ExtensionInstallReceiver.notifyReplaced(context, installed.pkgName)
            return
        }
        // TrustExtension.isTrusted always returns true in debug, so that loader cannot report Untrusted.
        // Deliver the real installed package's metadata at the manager's receiver boundary. The listener,
        // both manager flows, source deregistration, trust persistence and APK reload remain production code.
        val listenerType = ExtensionInstallReceiver.Listener::class.java
        val listener = ExtensionManager::class.java.declaredClasses.single { listenerType.isAssignableFrom(it) }
            .getDeclaredConstructor(ExtensionManager::class.java)
            .apply { isAccessible = true }
            .newInstance(manga) as ExtensionInstallReceiver.Listener
        listener.onExtensionUntrusted(revoked)
    }

    private suspend fun requireMangaFire(): Extension.Installed = withTimeout(LOCAL_TIMEOUT) {
        val (_, pending) = combine(manga.installedExtensionsFlow, manga.untrustedExtensionsFlow) { loaded, untrusted ->
            loaded.any { it.pkgName == MANGAFIRE_PACKAGE } to untrusted.find { it.pkgName == MANGAFIRE_PACKAGE }
        }.first { (loaded, blocked) -> loaded || blocked != null }
        if (pending != null) manga.trust(pending)
        val installed = manga.installedExtensionsFlow.first { list -> list.any { it.pkgName == MANGAFIRE_PACKAGE } }
            .single { it.pkgName == MANGAFIRE_PACKAGE }
        assertEquals(MANGAFIRE_PACKAGE, manga.getExtensionPackage(MANGAFIRE_SOURCE))
        sources.sources.first { list -> list.any { it.id == MANGAFIRE_SOURCE && it is HttpSource } }
        assertEquals("MangaFire", sources.get(MANGAFIRE_SOURCE)?.name)
        installed
    }

    private suspend fun requireAnimePahe(): AnimeExtension.Installed = withTimeout(LOCAL_TIMEOUT) {
        anime.untrustedExtensionsFlow.value.find { it.pkgName == ANIMEPAHE_PACKAGE }?.let { anime.trust(it) }
        val installed = anime.installedExtensionsFlow.first { list -> list.any { it.pkgName == ANIMEPAHE_PACKAGE } }
            .single { it.pkgName == ANIMEPAHE_PACKAGE }
        assertEquals(ANIMEPAHE_PACKAGE, anime.getExtensionPackage(ANIMEPAHE_SOURCE))
        animeSources.catalogueSources.first { list -> list.any { it.id == ANIMEPAHE_SOURCE && it is AnimeHttpSource } }
        assertEquals("AnimePahe", animeSources.get(ANIMEPAHE_SOURCE)?.name)
        installed
    }

    private suspend fun preserveStores(refresh: Boolean) {
        val mangaStores = Injekt.get<GetExtensionStores>()
        val animeStores = Injekt.get<GetAnimeExtensionStores>()
        val savedManga = mangaStores.get()
        val savedAnime = animeStores.get()
        onCleanup {
            val current = mangaStores.get()
            val originalUrls = savedManga.map { it.indexUrl }.toSet()
            current.filterNot { it.indexUrl in originalUrls }.forEach {
                Injekt.get<RemoveExtensionStore>()(it.indexUrl)
            }
            for (store in savedManga - current.toSet()) {
                Injekt.get<Database>().extension_storeQueries.upsert(
                    store.indexUrl,
                    store.name,
                    store.badgeLabel,
                    store.signingKey,
                    store.contact.website,
                    store.contact.discord,
                    store.isLegacy,
                    store.extensionListUrl,
                )
            }
            assertEquals(savedManga.toSet(), mangaStores.get().toSet())
            if (refresh) {
                manga.findAvailableExtensions()
                withTimeout(LOCAL_TIMEOUT) {
                    manga.availableExtensionsFlow.first { list -> list.all { it.store.indexUrl in originalUrls } }
                }
            }
        }
        onCleanup {
            val current = animeStores.get()
            val originalUrls = savedAnime.map { it.indexUrl }.toSet()
            current.filterNot { it.indexUrl in originalUrls }.forEach {
                Injekt.get<RemoveAnimeExtensionStore>()(it.indexUrl)
            }
            for (store in savedAnime - current.toSet()) {
                Injekt.get<AnimeDatabase>().anime_extension_storeQueries.upsert(
                    store.indexUrl,
                    store.name,
                    store.badgeLabel,
                    store.signingKey,
                    store.contact.website,
                    store.contact.discord,
                    store.isLegacy,
                    store.extensionListUrl,
                )
            }
            assertEquals(savedAnime.toSet(), animeStores.get().toSet())
            if (refresh) {
                anime.findAvailableExtensions()
                assertTrue(anime.availableExtensionsFlow.value.all { it.store.indexUrl in originalUrls })
            }
        }
    }

    @Test
    fun browseMangaFireLiveAndOpenMangaDetailInUi() {
        useLocalStorage()
        remember(mangaPrefs.lastUsedSource)
        setForTest(mangaPrefs.sourceDisplayMode, LibraryDisplayMode.List)
        setForTest(mangaPrefs.hideInLibraryItems, false)
        val books = Injekt.get<MangaRepository>()
        val before = runBlocking {
            requireMangaFire()
            books.getMangaBySourceId(MANGAFIRE_SOURCE).map { it.id }.toSet()
        }
        suspend fun newTitles() = books.getMangaBySourceId(MANGAFIRE_SOURCE).filterNot { it.id in before }
        onCleanup {
            for (book in newTitles()) books.deleteManga(book.id)
        }

        push(BrowseSourceScreen(MANGAFIRE_SOURCE, GetRemoteManga.QUERY_POPULAR))
        // Only the real paging source can insert these rows. Read the current ranking from them.
        await("live MangaFire catalogue in the app database", NETWORK_TIMEOUT) { newTitles().size >= 2 }
        val entries = runBlocking { newTitles() }.associateBy { it.title }
        val titles = SemanticsMatcher("MangaFire titles") { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text in entries }
        }
        val results = compose.onAllNodes(titles and hasClickAction())
        compose.waitUntil("two visible MangaFire entries", LOCAL_TIMEOUT) {
            results.fetchSemanticsNodes().indices.count { results[it].isDisplayed() } >= 2
        }
        val entry = results.fetchSemanticsNodes().indices.first { results[it].isDisplayed() }
        val title = results[entry].fetchSemanticsNode().config[SemanticsProperties.Text]
            .first { it.text in entries }.text
        val selected = entries.getValue(title)
        results[entry].performClick()
        await("MangaScreen") { compose.runOnUiThread { navigator?.lastItem is MangaScreen } }
        // Voyager pushes synchronously, but the detail model only starts its fetch when composed.
        // Advance the transition before the database-only wait, which cannot drive Compose frames.
        compose.waitForIdle()
        val chapters = Injekt.get<GetChaptersByMangaId>()
        await("MangaFire chapters for $title", NETWORK_TIMEOUT) {
            chapters.await(selected.id).any { it.name.isNotBlank() && it.url.isNotBlank() }
        }
        val count = runBlocking { chapters.await(selected.id, applyFilter = true).size }
        assertTrue(count > 0)
        visibleText(title)
        scrollTo(hasText(context.pluralStringResource(MR.plurals.manga_num_chapters, count, count)))
    }

    @Test
    fun browseAnimePaheHandles403GracefullyAndHttpAnimeSourceStreamsEndToEnd() {
        preparePlayer()
        runBlocking { requireAnimePahe() }
        cleanAnimeRowsAfterTest(ANIMEPAHE_SOURCE)
        val pahe = animeSources.get(ANIMEPAHE_SOURCE) as AnimeHttpSource
        withoutWebViewChallenges(pahe) { forbidden ->
            push(BrowseAnimeSourceScreen(ANIMEPAHE_SOURCE))
            visibleText("AnimePahe")
            val titles = compose.onAllNodes(hasTestTag("anime_cover_item") and hasClickAction())
            val retry = compose.onAllNodes(hasText(label(MR.strings.action_retry)) and hasClickAction())
            compose.waitUntil("live AnimePahe tiles or retry after HTTP 403", NETWORK_TIMEOUT) {
                titles.fetchSemanticsNodes().indices.any { titles[it].isDisplayed() } ||
                    (forbidden.get() && retry.fetchSemanticsNodes().indices.any { retry[it].isDisplayed() })
            }
            if (titles.fetchSemanticsNodes().isEmpty()) {
                assertTrue("A retry is only expected for an actual HTTP 403", forbidden.get())
                text(MR.strings.action_retry).assertIsEnabled()
            } else {
                titles[0].assertIsDisplayed()
            }
            compose.runOnUiThread { checkNotNull(navigator).pop() }
            tag("nav_library")
        }

        val http = loopback()
        val source = LoopbackAnimeSource(http, unique)
        register(source)
        cleanAnimeRowsAfterTest(source.id)
        push(BrowseAnimeSourceScreen(source.id))
        node(hasTestTag("anime_cover_item") and hasText(source.title)).assertIsDisplayed().performClick()
        tag("anime.detail.title").assertTextEquals(source.title)
        val detail = compose.runOnUiThread { checkNotNull(navigator).lastItem as AnimeScreen }
        val show = runBlocking { Injekt.get<AnimeRepository>().getMangaById(detail.animeId) }
        assertEquals(source.id, show.source)
        val episodes = Injekt.get<GetEpisodesByAnimeId>()
        await("source episode persisted") { episodes.await(show.id).size == 1 }
        val episode = runBlocking { episodes.await(show.id).single() }
        assertEquals("/watch/1", episode.url)
        // Wait for the detail model to observe the episode before scrolling the lazy list.
        tag("anime.detail.resume")
        val episodeRow = scrollTo(hasTestTag("anime.episode.${episode.id}"), hasTestTag("anime.detail.list"))
        assertFalse(http.calls.any { it.route == "GET /bars.mp4" })

        // The click starts an ID-only PlayerActivity request. EpisodeLoader must fetch the hoster and
        // resolve its video over HTTP before the native player can request bars.mp4 with its token.
        playFromUi(160, 90, click = { episodeRow.performClick() }) {
            assertEquals(source.videoUrl, mpv { getPropertyString("path") })
            expect("streamed playback clock") { (getPropertyDouble("time-pos") ?: 0.0) > 0.75 }
            val calls = http.calls.map { it.route }
            for (path in listOf("/popular", "/show", "/show/episodes", "/watch/1", "/host", "/bars.mp4")) {
                assertTrue("Missing $path in $calls", "GET $path" in calls)
            }
            assertTrue(calls.indexOf("GET /watch/1") < calls.indexOf("GET /host"))
            assertTrue(calls.indexOf("GET /host") < calls.indexOf("GET /bars.mp4"))
        }
        tag("anime.detail.list")
    }

    private fun cleanAnimeRowsAfterTest(sourceId: Long) {
        val shows = Injekt.get<AnimeRepository>()
        val before = runBlocking { shows.getMangaBySourceId(sourceId).map { it.id }.toSet() }
        onCleanup {
            shows.getMangaBySourceId(sourceId).filterNot { it.id in before }.forEach { shows.deleteManga(it.id) }
        }
    }

    private fun push(screen: Screen) {
        tag("nav_library")
        // MainActivity has no source-ID shortcut. Use the actual root navigator and its screen models.
        val field = MainActivity::class.java.getDeclaredField("navigator").apply { isAccessible = true }
        val main = compose.activity
        await("MainActivity navigator") {
            compose.runOnUiThread { field.get(main) is Navigator }
        }
        compose.runOnUiThread {
            navigator = (field.get(main) as Navigator).apply { push(screen) }
        }
        gone(hasTestTag("nav_library"))
    }

    private fun register(source: AnimeHttpSource) {
        // The repository and PlayerLibrary both use the singleton registry, which has no public test hook.
        val field = AndroidAnimeSourceManager::class.java.getDeclaredField("sources").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val registry = field.get(animeSources) as MutableStateFlow<Map<Long, AnimeSource>>
        registry.update { current ->
            check(source.id !in current)
            current + (source.id to source)
        }
        onCleanup {
            registry.update { if (it[source.id] === source) it - source.id else it }
            assertNull(animeSources.get(source.id))
        }
        assertSame(source, animeSources.get(source.id))
    }

    private fun withoutWebViewChallenges(source: AnimeHttpSource, block: (AtomicBoolean) -> Unit) {
        // Keep the installed source and its real HTTP response. A headless run must surface a challenge
        // to the screen's error/retry path instead of starting an interactive WebView.
        val client = source.client
        val owner = if (client === source.client) client else Injekt.get<NetworkHelper>().client
        val field = OkHttpClient::class.java.getDeclaredField("interceptors").apply { isAccessible = true }
        val original = owner.interceptors
        val forbidden = AtomicBoolean()
        val observer = Interceptor { chain ->
            chain.proceed(chain.request()).also { if (it.code == 403) forbidden.set(true) }
        }
        try {
            field.set(owner, original.filterNot { it is WebViewInterceptor } + observer)
            val active = source.client.interceptors
            check(observer in active && active.none { it is WebViewInterceptor })
            block(forbidden)
        } finally {
            field.set(owner, original)
        }
    }

    private companion object {
        const val MANGAFIRE_SOURCE = 6084907896154116083L
        const val KEIYOUSHI = "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.pb"
        const val YUZONO = "https://raw.githubusercontent.com/yuzono/anime-repo/repo/index.min.json"
        const val LOCAL_TIMEOUT = 30_000L
        const val NETWORK_TIMEOUT = 90_000L
    }
}
