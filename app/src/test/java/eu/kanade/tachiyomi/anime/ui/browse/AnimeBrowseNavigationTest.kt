package eu.kanade.tachiyomi.anime.ui.browse

import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.Navigator
import eu.kanade.presentation.anime.setting.invalidLanguageCode
import eu.kanade.tachiyomi.anime.ui.AnimeRoutes
import eu.kanade.tachiyomi.anime.ui.category.AnimeCategoryScreen
import eu.kanade.tachiyomi.anime.ui.detail.AnimeScreen
import eu.kanade.tachiyomi.anime.ui.download.AnimeDownloadQueueScreen
import eu.kanade.tachiyomi.anime.ui.setting.CustomButtonsScreen
import eu.kanade.tachiyomi.anime.ui.setting.SettingsAnimeBrowseScreen
import eu.kanade.tachiyomi.anime.ui.setting.SettingsAnimeLibraryScreen
import eu.kanade.tachiyomi.anime.ui.setting.SettingsPlayerScreen
import eu.kanade.tachiyomi.anime.ui.stats.AnimeStatsScreen
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import io.mockk.verifySequence
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.anime.model.Anime
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream

internal class AnimeBrowseNavigationTest {
    @Test
    fun `source results expand details while queue and migration keep library defaults`() {
        val navigator = mockk<Navigator>(relaxUnitFun = true)
        val anime = Anime.create().copy(id = 42)
        val detail = AnimeRoutes.animeDetailScreen
        try {
            AnimeRoutes.animeDetailScreen = { AnimeScreen(it) }
            navigator.openAnime(anime, fromSource = true)
            navigator.openAnime(anime)
            verifySequence {
                navigator.push(AnimeScreen(42, fromSource = true))
                navigator.push(AnimeScreen(42))
            }
        } finally {
            AnimeRoutes.animeDetailScreen = detail
        }
    }

    @Test
    fun `browse routes resolve independently of the detail screen and survive navigation state restoration`() {
        val detail = AnimeRoutes.animeDetailScreen
        val source = AnimeRoutes.animeBrowseSourceScreen
        val search = AnimeRoutes.animeGlobalSearchScreen
        val stores = AnimeRoutes.animeExtensionStoresScreen
        val category = AnimeRoutes.animeCategoryScreen
        val downloads = AnimeRoutes.animeDownloadQueueScreen
        val stats = AnimeRoutes.animeStatsScreen
        val buttons = AnimeRoutes.customButtonsScreen
        val settings = AnimeRoutes.playerSettingsScreen
        try {
            registerAnimeBrowseRoutes()
            AnimeRoutes.animeDetailScreen shouldBe detail
            val screens = listOf(
                requireNotNull(AnimeRoutes.animeBrowseSourceScreen)(42, "space", 7),
                requireNotNull(AnimeRoutes.animeGlobalSearchScreen)("space"),
                requireNotNull(AnimeRoutes.animeExtensionStoresScreen)(),
                requireNotNull(AnimeRoutes.animeCategoryScreen)(),
                requireNotNull(AnimeRoutes.animeDownloadQueueScreen)(),
                requireNotNull(AnimeRoutes.animeStatsScreen)(),
                requireNotNull(AnimeRoutes.customButtonsScreen)(),
                requireNotNull(AnimeRoutes.playerSettingsScreen)(),
                SettingsAnimeBrowseScreen,
                SettingsAnimeLibraryScreen,
            )
            screens.map { it::class } shouldBe listOf(
                BrowseAnimeSourceScreen::class,
                AnimeGlobalSearchScreen::class,
                AnimeExtensionStoresScreen::class,
                AnimeCategoryScreen::class,
                AnimeDownloadQueueScreen::class,
                AnimeStatsScreen::class,
                CustomButtonsScreen::class,
                SettingsPlayerScreen::class,
                SettingsAnimeBrowseScreen::class,
                SettingsAnimeLibraryScreen::class,
            )
            screens.forEach { screen ->
                val buffer = ByteArrayOutputStream()
                ObjectOutputStream(buffer).use { it.writeObject(screen) }
                val restored = ObjectInputStream(ByteArrayInputStream(buffer.toByteArray())).use {
                    it.readObject() as Screen
                }
                restored.key shouldBe screen.key
                restored::class shouldBe screen::class
            }
        } finally {
            AnimeRoutes.animeBrowseSourceScreen = source
            AnimeRoutes.animeGlobalSearchScreen = search
            AnimeRoutes.animeExtensionStoresScreen = stores
            AnimeRoutes.animeCategoryScreen = category
            AnimeRoutes.animeDownloadQueueScreen = downloads
            AnimeRoutes.animeStatsScreen = stats
            AnimeRoutes.customButtonsScreen = buttons
            AnimeRoutes.playerSettingsScreen = settings
        }
    }

    @Test
    fun `audio and subtitle languages accept two and three letter codes and allow clearing`() {
        invalidLanguageCode("") shouldBe null
        invalidLanguageCode("ja, eng, fr") shouldBe null
        invalidLanguageCode("en, utf-8, Spanish") shouldBe "utf-8"
    }
}
