package eu.kanade.tachiyomi.data.backup.restore

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.net.toUri
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import eu.kanade.domain.extension.interactor.InstallMissingExtensions
import eu.kanade.tachiyomi.data.BackupRestoreStatus
import eu.kanade.tachiyomi.data.backup.BackupNotifier
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.isRunning
import eu.kanade.tachiyomi.util.system.setForegroundSafely
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class BackupRestoreJob(private val context: Context, workerParams: WorkerParameters) :
    CoroutineWorker(context, workerParams) {

    private val notifier = BackupNotifier(context)

    // KMK -->
    private val backupRestoreStatus: BackupRestoreStatus = Injekt.get()
    // KMK <--

    override suspend fun doWork(): Result {
        val uri = inputData.getString(LOCATION_URI_KEY)?.toUri()
        val options = inputData.getBooleanArray(OPTIONS_KEY)?.let { RestoreOptions.fromBooleanArray(it) }

        if (uri == null || options == null) {
            return Result.failure()
        }

        // KMK -->
        backupRestoreStatus.start()
        // KMK <--

        val isSync = inputData.getBoolean(SYNC_KEY, false)

        setForegroundSafely()

        return try {
            // KMK -->
            BackupRestorer(context, notifier, isSync, ::installExtensions).restore(uri, options, scopeOf(inputData))
            // KMK <--
            Result.success()
        } catch (e: Exception) {
            if (e is CancellationException) {
                notifier.showRestoreError(context.stringResource(MR.strings.restoring_backup_canceled))
                Result.success()
            } else {
                logcat(LogPriority.ERROR, e)
                notifier.showRestoreError(e.message)
                Result.failure()
            }
        } finally {
            context.cancelNotification(Notifications.ID_RESTORE_PROGRESS)
            // KMK -->
            backupRestoreStatus.stop()
            // KMK <--
        }
    }

    // KMK -->
    private suspend fun installExtensions(scope: RestoreScope): String = try {
        with(notifier) {
            showRestoreProgress(context.stringResource(KMR.strings.missing_extensions_title))
                .show(Notifications.ID_RESTORE_PROGRESS)
        }
        val result = Injekt.get<InstallMissingExtensions>().afterRestore(scope)
        context.stringResource(KMR.strings.missing_extensions_summary, result.installed, result.remaining)
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        logcat(LogPriority.ERROR, e)
        context.stringResource(KMR.strings.missing_extensions_error)
    }
    // KMK <--

    override suspend fun getForegroundInfo(): ForegroundInfo {
        return ForegroundInfo(
            Notifications.ID_RESTORE_PROGRESS,
            notifier.showRestoreProgress().build(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            },
        )
    }

    companion object {
        fun isRunning(context: Context): Boolean {
            return context.workManager.isRunning(TAG)
        }

        internal fun scopeOf(input: Data) = input.getString(SCOPE_KEY)?.let(RestoreScope::valueOf) ?: RestoreScope.UNIFIED

        internal fun restoreInput(uri: String, options: RestoreOptions, sync: Boolean, scope: RestoreScope) = workDataOf(
            LOCATION_URI_KEY to uri,
            SYNC_KEY to sync,
            OPTIONS_KEY to options.forScope(scope).asBooleanArray(),
            SCOPE_KEY to scope.name,
        )

        fun start(
            context: Context,
            uri: Uri,
            options: RestoreOptions,
            sync: Boolean = false,
            scope: RestoreScope = RestoreScope.UNIFIED,
        ) {
            val request = OneTimeWorkRequestBuilder<BackupRestoreJob>()
                .addTag(TAG)
                .setInputData(restoreInput(uri.toString(), options, sync, scope))
                .build()
            context.workManager.enqueueUniqueWork(TAG, ExistingWorkPolicy.KEEP, request)
        }

        fun stop(context: Context) {
            context.workManager.cancelUniqueWork(TAG)
            // KMK -->
            val backupRestoreStatus: BackupRestoreStatus = Injekt.get()
            runBlocking { backupRestoreStatus.stop() }
            // KMK <--
        }
    }
}

private const val TAG = "BackupRestore"

private const val LOCATION_URI_KEY = "location_uri" // String
private const val SYNC_KEY = "sync" // Boolean
private const val OPTIONS_KEY = "options" // BooleanArray
private const val SCOPE_KEY = "restore_scope"
