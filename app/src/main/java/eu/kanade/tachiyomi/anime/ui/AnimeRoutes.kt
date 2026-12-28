package eu.kanade.tachiyomi.anime.ui

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import cafe.adriel.voyager.core.screen.Screen
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.player.PlayerActivity

/**
 * Shared route registry decoupling Anime Library/Detail screens from Anime Browse/Settings screens.
 * Populated during app initialization (and defaults lazily when concrete screens register themselves).
 */
object AnimeRoutes {
    var animeDetailScreen: ((animeId: Long) -> Screen)? = null
    var animeBrowseSourceScreen: ((sourceId: Long, query: String?, savedSearchId: Long?) -> Screen)? = null
    var animeGlobalSearchScreen: ((query: String) -> Screen)? = null
    var animeExtensionStoresScreen: (() -> Screen)? = null
    var animeCategoryScreen: (() -> Screen)? = null
    var animeDownloadQueueScreen: (() -> Screen)? = null
    var animeStatsScreen: (() -> Screen)? = null
    var customButtonsScreen: (() -> Screen)? = null
    var playerSettingsScreen: (() -> Screen)? = null

    fun createPlayerIntent(context: Context, animeId: Long, episodeId: Long): Intent =
        PlayerActivity.newIntent(context, animeId, episodeId)

    fun notificationIntent(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(action)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE)
    }
}
