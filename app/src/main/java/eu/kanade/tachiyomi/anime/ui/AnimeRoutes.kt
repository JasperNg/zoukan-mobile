package eu.kanade.tachiyomi.anime.ui

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import cafe.adriel.voyager.core.screen.Screen
import eu.kanade.tachiyomi.anime.ui.detail.rethrowIfFatal
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.player.ExternalIntents
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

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

    internal suspend fun launchPlayer(
        context: Context,
        animeId: Long,
        episodeId: Long,
        external: ExternalIntents,
        launchExternal: (Intent) -> Unit,
    ) {
        val launched = tryExternalPlayer(
            preferences = Injekt.get(),
            resolve = { external.getExternalIntent(context, animeId, episodeId) },
            canLaunch = { intent ->
                context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) != null
            },
            launch = launchExternal,
        )
        if (!launched) context.startActivity(PlayerActivity.newIntent(context, animeId, episodeId))
    }

    internal suspend fun tryExternalPlayer(
        preferences: PlayerPreferences,
        resolve: suspend () -> Intent?,
        canLaunch: (Intent) -> Boolean,
        launch: (Intent) -> Unit,
    ): Boolean {
        if (!preferences.alwaysUseExternalPlayer().get()) return false
        val target = preferences.externalPlayerPreference().get()
        if (target.isBlank()) return false
        return try {
            val intent = resolve() ?: return false
            // ExternalIntents leaves ACTION_VIEW implicit when the selected package has disappeared.
            if ((intent.component?.packageName ?: intent.`package`) != target || !canLaunch(intent)) return false
            launch(intent)
            true
        } catch (error: Throwable) {
            error.rethrowIfFatal()
            logcat(LogPriority.WARN, error) { "Falling back to the built-in player" }
            false
        }
    }

    fun notificationIntent(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(action)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE)
    }
}
