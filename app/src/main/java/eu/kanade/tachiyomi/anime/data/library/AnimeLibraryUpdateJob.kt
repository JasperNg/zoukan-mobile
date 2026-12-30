package eu.kanade.tachiyomi.anime.data.library

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import eu.kanade.tachiyomi.util.system.activeNetworkState
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.notify
import eu.kanade.tachiyomi.util.system.setForegroundSafely
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import logcat.LogPriority
import tachiyomi.anime.domain.library.service.LibraryPreferences
import tachiyomi.anime.domain.library.service.LibraryPreferences.Companion.DEVICE_CHARGING
import tachiyomi.anime.domain.library.service.LibraryPreferences.Companion.DEVICE_NETWORK_NOT_METERED
import tachiyomi.anime.domain.library.service.LibraryPreferences.Companion.DEVICE_ONLY_ON_WIFI
import tachiyomi.core.common.util.system.MemoryTier
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.TimeUnit

class AnimeLibraryUpdateJob(private val context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val notifier by lazy { Injekt.get<AnimeLibraryUpdateNotifier>() }
    private val cancel by lazy { WorkManager.getInstance(context).createCancelPendingIntent(id) }

    override suspend fun getForegroundInfo() = ForegroundInfo(
        AnimeLibraryUpdateNotifier.PROGRESS,
        notifier.progress(0, 0, cancel),
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
    )

    override suspend fun doWork(): Result {
        // The periodic work is only a trigger. Canceling the foreground run must leave the
        // recurring schedule intact, and a manual run must not overlap an automatic one.
        if (SCHEDULE in tags) {
            val restrictions = Injekt.get<LibraryPreferences>().autoUpdateDeviceRestrictions().get()
            val request = OneTimeWorkRequestBuilder<AnimeLibraryUpdateJob>()
                .addTag(AUTO)
                .setConstraints(constraints(restrictions))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(TAG, ExistingWorkPolicy.KEEP, request).await()
            return Result.success()
        }
        if (AUTO in tags) {
            val restrictions = Injekt.get<LibraryPreferences>().autoUpdateDeviceRestrictions().get()
            if (DEVICE_ONLY_ON_WIFI in restrictions && !context.activeNetworkState().isWifi) return Result.retry()
        }
        setForegroundSafely()
        progress.value = 0f
        return try {
            val report = Injekt.get<AnimeLibraryUpdater>().update(
                maxSources = MemoryTier.maxConcurrentLibraryUpdateSources(context),
                categoryId = inputData.getLong(CATEGORY, -1L),
                animeIds = inputData.getLongArray(IDS)?.toSet().orEmpty(),
            ) { current, total ->
                if (total > 0) {
                    // Concurrent source updates can report completed counts out of order.
                    progress.update { it?.coerceAtLeast(current.toFloat() / total) }
                }
                context.notify(AnimeLibraryUpdateNotifier.PROGRESS, notifier.progress(current, total, cancel))
            }
            notifier.showResult(report)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            Result.failure()
        } finally {
            progress.value = null
            context.cancelNotification(AnimeLibraryUpdateNotifier.PROGRESS)
        }
    }

    companion object {
        // Only the unique foreground run publishes progress. Null means no update is running.
        private val progress = MutableStateFlow<Float?>(null)
        val updateProgress = progress.asStateFlow()

        private const val TAG = "AnimeLibraryUpdate"
        private const val AUTO = "AnimeLibraryUpdate-auto"
        private const val SCHEDULE = "AnimeLibraryUpdate-schedule"
        private const val CATEGORY = "category"
        private const val IDS = "anime_ids"

        fun setupTask(context: Context, prefInterval: Int? = null) {
            val preferences = Injekt.get<LibraryPreferences>()
            val interval = prefInterval ?: preferences.autoUpdateInterval().get()
            val work = WorkManager.getInstance(context)
            if (interval <= 0) {
                work.cancelUniqueWork(SCHEDULE)
                work.cancelAllWorkByTag(AUTO)
                return
            }
            val request = PeriodicWorkRequestBuilder<AnimeLibraryUpdateJob>(interval.toLong(), TimeUnit.HOURS)
                .addTag(SCHEDULE)
                .setConstraints(constraints(preferences.autoUpdateDeviceRestrictions().get()))
                .build()
            work.enqueueUniquePeriodicWork(SCHEDULE, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        private fun constraints(restrictions: Set<String>): Constraints {
            val unmetered = DEVICE_NETWORK_NOT_METERED in restrictions
            val network = NetworkRequest.Builder().apply {
                removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                if (DEVICE_ONLY_ON_WIFI in restrictions) addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                if (unmetered) addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            }.build()
            return Constraints.Builder()
                .setRequiredNetworkRequest(network, if (unmetered) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .setRequiresCharging(DEVICE_CHARGING in restrictions)
                .setRequiresBatteryNotLow(true)
                .build()
        }

        fun startNow(context: Context, categoryId: Long = -1L, animeIds: LongArray = longArrayOf()) {
            val request = OneTimeWorkRequestBuilder<AnimeLibraryUpdateJob>()
                .setInputData(workDataOf(CATEGORY to categoryId, IDS to animeIds))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(TAG, ExistingWorkPolicy.KEEP, request)
        }

        fun stop(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(TAG)
        }
    }
}
