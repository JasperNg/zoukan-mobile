package eu.kanade.tachiyomi.anime.extension

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import eu.kanade.domain.anime.extension.interactor.RefreshAnimeExtensionStores
import eu.kanade.tachiyomi.anime.preferences.AnimePreferences
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import logcat.LogPriority
import mihon.domain.extension.anime.interactor.GetAnimeExtensionStoreCountAsFlow
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.TimeUnit

class AnimeExtensionUpdateJob(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        return try {
            // A scheduled check with no configured stores must not instantiate any APK loaders.
            if (Injekt.get<GetAnimeExtensionStoreCountAsFlow>()().first() == 0L) {
                Injekt.get<AnimeSourcePreferences>().animeExtensionUpdatesCount().set(0)
                Injekt.get<AnimeExtensionInstallNotifier>().dismiss()
                return Result.success()
            }
            val manager = Injekt.get<AnimeExtensionManager>()
            Injekt.get<RefreshAnimeExtensionStores>()()
            manager.isInitialized.first { it }
            val names = manager.installedExtensionsFlow.value.filter { it.hasUpdate }.map { it.name }
            Injekt.get<AnimeExtensionInstallNotifier>().promptUpdates(names)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            Result.retry()
        }
    }

    companion object {
        private const val NAME = "AnimeExtensionUpdate"

        fun setupTask(context: Context, enabled: Boolean = Injekt.get<AnimePreferences>().autoUpdateExtensions().get()) {
            val work = WorkManager.getInstance(context)
            if (!enabled) {
                work.cancelUniqueWork(NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<AnimeExtensionUpdateJob>(12, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            work.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
