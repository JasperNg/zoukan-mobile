package eu.kanade.tachiyomi.anime.ui.browse

import cafe.adriel.voyager.navigator.Navigator
import eu.kanade.tachiyomi.anime.ui.AnimeRoutes
import eu.kanade.tachiyomi.anime.ui.category.AnimeCategoryScreen
import eu.kanade.tachiyomi.anime.ui.detail.AnimeScreen
import eu.kanade.tachiyomi.anime.ui.download.AnimeDownloadQueueScreen
import eu.kanade.tachiyomi.anime.ui.setting.CustomButtonsScreen
import eu.kanade.tachiyomi.anime.ui.setting.SettingsPlayerScreen
import eu.kanade.tachiyomi.anime.ui.stats.AnimeStatsScreen
import tachiyomi.anime.domain.anime.model.Anime

/** Register the browse and settings destinations alongside the library's detail route at app startup. */
fun registerAnimeBrowseRoutes() {
    AnimeRoutes.animeBrowseSourceScreen = ::BrowseAnimeSourceScreen
    AnimeRoutes.animeGlobalSearchScreen = ::AnimeGlobalSearchScreen
    AnimeRoutes.animeExtensionStoresScreen = { AnimeExtensionStoresScreen() }
    AnimeRoutes.animeCategoryScreen = ::AnimeCategoryScreen
    AnimeRoutes.animeDownloadQueueScreen = ::AnimeDownloadQueueScreen
    AnimeRoutes.animeStatsScreen = ::AnimeStatsScreen
    AnimeRoutes.customButtonsScreen = ::CustomButtonsScreen
    AnimeRoutes.playerSettingsScreen = { SettingsPlayerScreen }
}

internal fun Navigator.openAnime(anime: Anime, fromSource: Boolean = false) {
    if (fromSource) {
        push(AnimeScreen(anime.id, fromSource = true))
    } else {
        AnimeRoutes.animeDetailScreen?.invoke(anime.id)?.let { push(it) }
    }
}
