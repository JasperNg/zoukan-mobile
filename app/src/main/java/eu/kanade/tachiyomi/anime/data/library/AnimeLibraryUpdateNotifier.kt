package eu.kanade.tachiyomi.anime.data.library

import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.anime.ui.AnimeRoutes
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.notificationBuilder
import eu.kanade.tachiyomi.util.system.notify
import tachiyomi.core.common.Constants
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import java.text.NumberFormat

class AnimeLibraryUpdateNotifier(
    private val context: Context,
    private val security: SecurityPreferences,
) {
    fun progress(current: Int, total: Int, cancel: PendingIntent) =
        context.notificationBuilder(Notifications.CHANNEL_LIBRARY_PROGRESS) {
            val percent = NumberFormat.getPercentInstance().format(current.toFloat() / total.coerceAtLeast(1))
            setContentTitle(context.stringResource(MR.strings.notification_updating_progress, percent))
            setProgress(total, current, total == 0)
            setSmallIcon(R.drawable.ic_refresh_24dp)
            setOnlyAlertOnce(true)
            setOngoing(true)
            addAction(R.drawable.ic_close_24dp, context.stringResource(MR.strings.action_cancel), cancel)
        }.build()

    fun showResult(report: AnimeLibraryUpdater.Report) {
        if (report.updates.isNotEmpty()) {
            context.notify(UPDATES, Notifications.CHANNEL_NEW_CHAPTERS) {
                setSmallIcon(R.drawable.ic_komikku)
                setContentTitle(context.stringResource(AYMR.strings.notification_new_episodes))
                setNumber(report.updates.values.sum())
                if (!security.hideNotificationContent.get()) {
                    val entries = report.updates.entries.take(8).joinToString { "${it.key} (${it.value})" }
                    setContentText(entries)
                    setStyle(NotificationCompat.BigTextStyle().bigText(entries))
                }
                setContentIntent(AnimeRoutes.notificationIntent(context, Constants.SHORTCUT_ANIME_UPDATES, UPDATES))
                setAutoCancel(true)
            }
        }
        if (report.failures == 0) {
            context.cancelNotification(ERROR)
        } else {
            context.notify(ERROR, Notifications.CHANNEL_LIBRARY_ERROR) {
                setSmallIcon(R.drawable.ic_warning_white_24dp)
                setContentTitle(context.pluralStringResource(MR.plurals.notification_update_error, report.failures, report.failures))
                setContentIntent(AnimeRoutes.notificationIntent(context, Constants.SHORTCUT_ANIMELIB, ERROR))
                setAutoCancel(true)
            }
        }
    }

    companion object {
        const val PROGRESS = -1101
        private const val ERROR = -1102
        private const val UPDATES = -1103
    }
}
