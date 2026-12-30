package eu.kanade.tachiyomi.anime.extension

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.util.system.isPackageInstalled
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.job
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class AnimeExtensionInstaller(
    private val context: Context,
    private val loader: AnimeExtensionLoader,
    private val network: NetworkHelper,
    private val notifier: AnimeExtensionInstallNotifier,
    // KMK -->
    private val installerMode: () -> BasePreferences.ExtensionInstaller,
    private val installSystem: suspend (File, BasePreferences.ExtensionInstaller) -> InstallStep,
    // KMK <--
) {
    private val installing = ConcurrentHashMap<String, Job>()

    internal fun packageChanges(): Flow<String> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_PACKAGE_REMOVED && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) {
                    return
                }
                intent.data?.schemeSpecificPart?.let { trySend(it) }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        awaitClose { context.unregisterReceiver(receiver) }
    }

    fun downloadAndInstall(extension: AnimeExtension.Available): Flow<InstallStep> = flow {
        val job = currentCoroutineContext().job
        check(installing.putIfAbsent(extension.pkgName, job) == null)
        try {
            notifier.installing(extension.pkgName, extension.name)
            emit(InstallStep.Pending)
            val apk = File.createTempFile("anime-extension-", ".apk", context.cacheDir)
            try {
                emit(InstallStep.Downloading)
                network.client.newCall(GET(extension.apkUrl)).awaitSuccess().use { response ->
                    val input = response.body.byteStream()
                    apk.outputStream().buffered().use { output ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count == -1) break
                            output.write(buffer, 0, count)
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                emit(InstallStep.Installing)
                // KMK -->
                emit(installDownloaded(apk, extension))
                // KMK <--
            } finally {
                apk.delete()
            }
        } finally {
            notifier.installing(extension.pkgName, null)
            installing.remove(extension.pkgName, job)
        }
    }.catch { error ->
        if (error is CancellationException || error !is Exception) throw error
        logcat(LogPriority.ERROR, error) { "Anime extension installation failed" }
        emit(InstallStep.Error)
    }.flowOn(Dispatchers.IO)

    // KMK -->
    internal suspend fun installDownloaded(apk: File, extension: AnimeExtension.Available): InstallStep {
        val mode = installerMode()
        if (mode == BasePreferences.ExtensionInstaller.PRIVATE) {
            loader.install(apk, extension)
            return InstallStep.Installed
        }
        // The manager reloads the installed package through TrustAnimeExtension after success.
        loader.verify(apk, extension)
        return installSystem(apk, mode)
    }
    // KMK <--

    fun cancelInstall(pkgName: String) {
        installing[pkgName]?.cancel()
    }

    fun uninstall(pkgName: String) {
        if (loader.uninstallPrivateExtension(pkgName)) return
        if (context.isPackageInstalled(pkgName)) {
            val intent = Intent(Intent.ACTION_DELETE, "package:$pkgName".toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
