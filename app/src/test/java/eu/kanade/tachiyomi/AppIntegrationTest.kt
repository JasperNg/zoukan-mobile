package eu.kanade.tachiyomi

import android.app.Application
import androidx.core.content.ContextCompat
import app.cash.sqldelight.db.SqlDriver
import eu.kanade.domain.anime.track.AnimeTrackSync
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.tachiyomi.anime.di.AnimeDatabaseDriver
import eu.kanade.tachiyomi.anime.ui.AnimeRoutes
import eu.kanade.tachiyomi.anime.ui.browse.AnimeExtensionStoresScreen
import eu.kanade.tachiyomi.anime.ui.browse.AnimeGlobalSearchScreen
import eu.kanade.tachiyomi.anime.ui.browse.BrowseAnimeSourceScreen
import eu.kanade.tachiyomi.anime.ui.category.AnimeCategoryScreen
import eu.kanade.tachiyomi.anime.ui.detail.AnimeScreen
import eu.kanade.tachiyomi.anime.ui.download.AnimeDownloadQueueScreen
import eu.kanade.tachiyomi.anime.ui.library.AnimeLibraryTab
import eu.kanade.tachiyomi.anime.ui.setting.CustomButtonsScreen
import eu.kanade.tachiyomi.anime.ui.setting.SettingsPlayerScreen
import eu.kanade.tachiyomi.anime.ui.stats.AnimeStatsScreen
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.ui.browse.BrowsePage
import eu.kanade.tachiyomi.ui.browse.BrowseTab
import eu.kanade.tachiyomi.ui.browse.browsePages
import eu.kanade.tachiyomi.ui.history.HistoryTab
import eu.kanade.tachiyomi.ui.home.HomeScreen
import eu.kanade.tachiyomi.ui.library.LibraryTab
import eu.kanade.tachiyomi.ui.more.MoreTab
import eu.kanade.tachiyomi.ui.player.AnimePlayerDownloads
import eu.kanade.tachiyomi.ui.player.PlayerDownloadBridge
import eu.kanade.tachiyomi.ui.player.PlayerTrackBridge
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.updates.UpdatesTab
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import org.junit.jupiter.api.Test
import tachiyomi.anime.data.AndroidAnimeDatabaseHandler
import tachiyomi.anime.data.AnimeDatabase
import tachiyomi.anime.data.AnimeDatabaseHandler
import tachiyomi.anime.domain.anime.interactor.GetAnime
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.data.AndroidDatabaseHandler
import tachiyomi.data.Database
import tachiyomi.data.DatabaseHandler
import tachiyomi.domain.libraryUpdateError.interactor.GetLibraryUpdateErrors
import tachiyomi.domain.manga.interactor.GetAllManga
import tachiyomi.domain.manga.interactor.GetManga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.registry.default.DefaultRegistrar
import java.util.concurrent.Executor

class AppIntegrationTest {
    @Test
    fun `application registers both database graphs, player services and all anime destinations`() {
        val previous = Injekt
        val scope = InjektScope(DefaultRegistrar())
        val app = mockk<Application>()
        val detail = AnimeRoutes.animeDetailScreen
        val source = AnimeRoutes.animeBrowseSourceScreen
        val search = AnimeRoutes.animeGlobalSearchScreen
        val stores = AnimeRoutes.animeExtensionStoresScreen
        val categories = AnimeRoutes.animeCategoryScreen
        val downloads = AnimeRoutes.animeDownloadQueueScreen
        val stats = AnimeRoutes.animeStatsScreen
        val buttons = AnimeRoutes.customButtonsScreen
        val settings = AnimeRoutes.playerSettingsScreen
        try {
            Injekt = scope
            // Defer AppModule's Android-only warmup just as the main looper does during registration.
            mockkStatic(ContextCompat::class) {
                every { ContextCompat.getMainExecutor(app) } returns mockk<Executor>(relaxUnitFun = true)
                app.registerAppModules()
            }
            scope.addSingleton<PreferenceStore>(InMemoryPreferenceStore())
            scope.addSingleton(mockk<SqlDriver>())
            scope.addSingleton(AnimeDatabaseDriver(mockk()))
            scope.addSingleton(mockk<NetworkHelper>())
            scope.addSingleton(mockk<TrackerManager>())

            scope.get<Application>() shouldBeSameInstanceAs app
            scope.get<DatabaseHandler>().shouldBeInstanceOf<AndroidDatabaseHandler>().db shouldBeSameInstanceAs scope.get<Database>()
            scope.get<AnimeDatabaseHandler>().shouldBeInstanceOf<AndroidAnimeDatabaseHandler>().db shouldBeSameInstanceAs
                scope.get<AnimeDatabase>()
            scope.get<GetManga>()
            scope.get<GetAllManga>()
            scope.get<GetLibraryUpdateErrors>()
            scope.get<GetAnime>()
            scope.get<PlayerPreferences>()
            scope.get<AnimeTrackSync>()
            scope.get<PlayerDownloadBridge>().shouldBeInstanceOf<AnimePlayerDownloads>()
            PlayerDownloadBridge.get() shouldBeSameInstanceAs scope.get<PlayerDownloadBridge>()
            PlayerTrackBridge.get() shouldBeSameInstanceAs scope.get<PlayerTrackBridge>()

            requireNotNull(AnimeRoutes.animeDetailScreen)(123) shouldBe AnimeScreen(123)
            requireNotNull(AnimeRoutes.animeBrowseSourceScreen)(7, null, null).shouldBeInstanceOf<BrowseAnimeSourceScreen>()
            requireNotNull(AnimeRoutes.animeGlobalSearchScreen)("test").shouldBeInstanceOf<AnimeGlobalSearchScreen>()
            requireNotNull(AnimeRoutes.animeExtensionStoresScreen)().shouldBeInstanceOf<AnimeExtensionStoresScreen>()
            requireNotNull(AnimeRoutes.animeCategoryScreen)().shouldBeInstanceOf<AnimeCategoryScreen>()
            requireNotNull(AnimeRoutes.animeDownloadQueueScreen)().shouldBeInstanceOf<AnimeDownloadQueueScreen>()
            requireNotNull(AnimeRoutes.animeStatsScreen)().shouldBeInstanceOf<AnimeStatsScreen>()
            requireNotNull(AnimeRoutes.customButtonsScreen)().shouldBeInstanceOf<CustomButtonsScreen>()
            requireNotNull(AnimeRoutes.playerSettingsScreen)() shouldBeSameInstanceAs SettingsPlayerScreen
        } finally {
            Injekt = previous
            AnimeRoutes.animeDetailScreen = detail
            AnimeRoutes.animeBrowseSourceScreen = source
            AnimeRoutes.animeGlobalSearchScreen = search
            AnimeRoutes.animeExtensionStoresScreen = stores
            AnimeRoutes.animeCategoryScreen = categories
            AnimeRoutes.animeDownloadQueueScreen = downloads
            AnimeRoutes.animeStatsScreen = stats
            AnimeRoutes.customButtonsScreen = buttons
            AnimeRoutes.playerSettingsScreen = settings
        }
    }

    @Test
    fun `bottom bar and rail share all six destinations in order with stable selectors`() {
        HomeScreen.destinations.map { it.tab } shouldBe listOf(
            LibraryTab,
            AnimeLibraryTab,
            UpdatesTab,
            HistoryTab,
            BrowseTab,
            MoreTab,
        )
        HomeScreen.destinations.map { it.tag } shouldBe listOf(
            "nav_library",
            "nav_anime",
            "nav_updates",
            "nav_history",
            "nav_browse",
            "nav_more",
        )
    }

    @Test
    fun `media selections survive recreation independently`() {
        val preferences = UiPreferences(InMemoryPreferenceStore())
        preferences.animeUpdates.set(true)
        preferences.animeBrowse.set(true)
        // KMK -->
        preferences.browsePageTag.set(BrowsePage.Migrate.tag)
        val snapshot = sequenceOf(
            preferences.animeUpdates,
            preferences.animeHistory,
            preferences.animeBrowse,
            preferences.browsePageTag,
        ).map { InMemoryPreferenceStore.InMemoryPreference(it.key(), it.get(), it.defaultValue()) }
        // KMK <--
        val restored = UiPreferences(InMemoryPreferenceStore(snapshot))
        restored.animeUpdates.get() shouldBe true
        restored.animeHistory.get() shouldBe false
        restored.animeBrowse.get() shouldBe true
        // KMK -->
        restored.browsePageTag.get() shouldBe BrowsePage.Migrate.tag
        // KMK <--
    }

    @Test
    fun `browse shortcuts follow feed visibility and order`() {
        browsePages(hideFeed = false, feedFirst = false) shouldBe listOf(
            BrowsePage.Sources,
            BrowsePage.Feed,
            BrowsePage.Extensions,
            BrowsePage.Migrate,
        )
        browsePages(hideFeed = false, feedFirst = true).first() shouldBe BrowsePage.Feed
        browsePages(hideFeed = true, feedFirst = true) shouldBe listOf(
            BrowsePage.Sources,
            BrowsePage.Extensions,
            BrowsePage.Migrate,
        )
    }
}
