package eu.kanade.tachiyomi.anime.data.download

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import eu.kanade.tachiyomi.anime.ui.AnimeRoutes
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.activeNetworkState
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.notificationBuilder
import eu.kanade.tachiyomi.util.system.notify
import eu.kanade.tachiyomi.util.system.setForegroundSafely
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map
import logcat.LogPriority
import tachiyomi.anime.domain.download.service.DownloadPreferences
import tachiyomi.core.common.Constants
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class AnimeDownloadJob(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private fun notification(done: Int, total: Int) =
        applicationContext.notificationBuilder(Notifications.CHANNEL_DOWNLOADER_PROGRESS) {
            setContentTitle(applicationContext.stringResource(MR.strings.download_notifier_downloader_title))
            setSmallIcon(android.R.drawable.stat_sys_download)
            setContentIntent(AnimeRoutes.notificationIntent(applicationContext, Constants.SHORTCUT_ANIME_DOWNLOADS, PROGRESS_ID))
            setOngoing(true)
            setOnlyAlertOnce(true)
            setProgress(total, done, total == 0)
            if (total > 0) setContentText("$done / $total")
            addAction(
                android.R.drawable.ic_media_pause,
                applicationContext.stringResource(MR.strings.action_pause),
                WorkManager.getInstance(applicationContext).createCancelPendingIntent(id),
            )
        }.build()

    override suspend fun getForegroundInfo() = ForegroundInfo(
        PROGRESS_ID,
        notification(0, 0),
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
    )

    override suspend fun doWork(): Result {
        if (Injekt.get<DownloadPreferences>().downloadOnlyOverWifi().get() && !applicationContext.activeNetworkState().isWifi) {
            return Result.retry()
        }
        val manager = Injekt.get<AnimeDownloadManager>()
        setForegroundSafely()
        applicationContext.cancelNotification(ERROR_ID)
        try {
            val failures = manager.runQueue { done, total ->
                applicationContext.notify(PROGRESS_ID, notification(done, total))
            }
            if (failures > 0) {
                applicationContext.notify(ERROR_ID, Notifications.CHANNEL_DOWNLOADER_ERROR) {
                    setContentTitle(applicationContext.stringResource(MR.strings.download_notifier_downloader_title))
                    setContentText(applicationContext.stringResource(MR.strings.download_notifier_title_error) + " ($failures)")
                    setSmallIcon(android.R.drawable.stat_notify_error)
                    setContentIntent(AnimeRoutes.notificationIntent(applicationContext, Constants.SHORTCUT_ANIME_DOWNLOADS, ERROR_ID))
                    setAutoCancel(true)
                }
            }
            return Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Could not resume the anime download queue" }
            return if (runAttemptCount < 3) Result.retry() else Result.failure()
        } finally {
            applicationContext.cancelNotification(PROGRESS_ID)
        }
    }

    companion object {
        private const val NAME = "AnimeDownloader"
        private const val PROGRESS_ID = -1201
        private const val ERROR_ID = -1202

        fun start(context: Context, wifiOnly: Boolean = Injekt.get<DownloadPreferences>().downloadOnlyOverWifi().get()) {
            val network = NetworkRequest.Builder().apply {
                removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                if (wifiOnly) addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            }.build()
            val constraints = Constraints.Builder()
                .setRequiredNetworkRequest(network, if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .setRequiresStorageNotLow(true)
                .build()
            val request = OneTimeWorkRequestBuilder<AnimeDownloadJob>().setConstraints(constraints).build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }

        fun stop(context: Context) = WorkManager.getInstance(context).cancelUniqueWork(NAME)

        fun isRunningFlow(context: Context) = WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(NAME)
            .map { list -> list.any { it.state == WorkInfo.State.RUNNING } }
    }
}
