package eu.kanade.tachiyomi.anime.extension

import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.notify
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class AnimeExtensionInstallNotifier(
    private val context: Context,
    private val securityPreferences: SecurityPreferences = Injekt.get(),
) {
    private val installing = linkedMapOf<String, String>()

    @Synchronized
    internal fun installing(pkgName: String, name: String?) {
        if (name == null) installing.remove(pkgName) else installing[pkgName] = name
        if (installing.isEmpty()) return context.cancelNotification(INSTALL)
        context.notify(INSTALL, Notifications.CHANNEL_EXTENSIONS_UPDATE) {
            setContentTitle(context.stringResource(MR.strings.ext_install_service_notif))
            if (!securityPreferences.hideNotificationContent.get()) {
                setContentText(installing.values.joinToString(", "))
            }
            setSmallIcon(R.drawable.ic_extension_24dp)
            setOngoing(true)
            setOnlyAlertOnce(true)
            setProgress(0, 0, true)
        }
    }

    fun promptUpdates(names: List<String>) {
        if (names.isEmpty()) return dismiss()
        context.notify(
            ID,
            Notifications.CHANNEL_EXTENSIONS_UPDATE,
        ) {
            setContentTitle(
                context.pluralStringResource(
                    MR.plurals.update_check_notification_ext_updates,
                    names.size,
                    names.size,
                ),
            )
            if (!securityPreferences.hideNotificationContent.get()) {
                val extNames = names.joinToString(", ")
                setContentText(extNames)
                setStyle(NotificationCompat.BigTextStyle().bigText(extNames))
            }
            setSmallIcon(R.drawable.ic_extension_24dp)
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
                setContentIntent(PendingIntent.getActivity(context, ID, it, PendingIntent.FLAG_IMMUTABLE))
            }
            setAutoCancel(true)
        }
    }

    fun dismiss() {
        context.cancelNotification(ID)
    }

    private companion object {
        const val ID = -1401
        const val INSTALL = -1402
    }
}
