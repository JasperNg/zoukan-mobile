package eu.kanade.tachiyomi.anime.extension

import android.graphics.drawable.Drawable
import eu.kanade.domain.anime.extension.interactor.TrustAnimeExtension
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import eu.kanade.tachiyomi.extension.model.InstallStep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import mihon.domain.extension.anime.repository.AnimeExtensionStoreRepository
import tachiyomi.anime.domain.source.model.StubSource
import tachiyomi.core.common.util.system.logcat
import java.util.Locale

/** Installed APKs and the catalogue are independent. Opening local anime never fetches a remote index. */
class AnimeExtensionManager(
    private val loader: AnimeExtensionLoader,
    private val installer: AnimeExtensionInstaller,
    private val repository: AnimeExtensionStoreRepository,
    private val preferences: AnimeSourcePreferences,
    private val trustExtension: TrustAnimeExtension,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val initialized = MutableStateFlow(false)
    val isInitialized = initialized.asStateFlow()
    private val installed = MutableStateFlow<List<AnimeExtension.Installed>>(emptyList())
    val installedExtensionsFlow = installed.asStateFlow()
    private val available = MutableStateFlow<List<AnimeExtension.Available>>(emptyList())
    val availableExtensionsFlow = available.asStateFlow()
    private val untrusted = MutableStateFlow<List<AnimeExtension.Untrusted>>(emptyList())
    val untrustedExtensionsFlow = untrusted.asStateFlow()

    private val packagesLock = Mutex()
    private val refreshLock = Mutex()

    @Volatile
    private var availableSources: Map<Long, StubSource> = emptyMap()

    init {
        scope.launch {
            installer.packageChanges()
                .catch { logcat(LogPriority.ERROR, it) { "Cannot observe installed anime packages" } }
                .collect { reload(it) }
        }
        scope.launch {
            // Re-evaluate trust after adding/removing a store, even when a package hasn't changed.
            combine(
                repository.getAllAsFlow().map { stores -> stores.map { it.indexUrl to it.signingKey } },
                preferences.showNsfwSource().changes(),
                preferences.trustedExtensions().changes(),
            ) { keys, showNsfw, trusted -> Triple(keys, showNsfw, trusted) }
                .distinctUntilChanged()
                .catch {
                    // A broken store observer should not block local playback or the download queue.
                    logcat(LogPriority.ERROR, it) { "Cannot observe trusted anime stores" }
                    initialized.value = true
                }
                .collect {
                    try {
                        packagesLock.withLock {
                            val results = loader.loadExtensions()
                            installed.value = results.filterIsInstance<AnimeLoadResult.Success>().map { it.extension }
                            untrusted.value = results.filterIsInstance<AnimeLoadResult.Untrusted>().map { it.extension }
                            updateStatuses()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logcat(LogPriority.ERROR, e) { "Failed to load installed anime extensions" }
                    } finally {
                        initialized.value = true
                    }
                }
        }
    }

    fun isTorrentSource(sourceId: Long) = installed.value.findSource(sourceId)?.isTorrent == true

    fun getExtensionPackage(sourceId: Long): String? = installed.value.findSource(sourceId)?.pkgName

    fun getExtensionPackageAsFlow(sourceId: Long): Flow<String?> =
        installed.map { it.findSource(sourceId)?.pkgName }.distinctUntilChanged()

    fun getAppIconForSource(sourceId: Long): Drawable? = installed.value.findSource(sourceId)?.icon

    private fun List<AnimeExtension.Installed>.findSource(id: Long) =
        find { extension -> extension.sources.any { it.id == id } }

    fun getSourceData(id: Long) = availableSources[id]

    /** The repository handles legacy JSON, inline protobuf, and separately hosted extension lists. */
    suspend fun findAvailableExtensions(): List<AnimeExtension.Available> = refreshLock.withLock {
        val extensions = repository.fetchExtensions()
        val sources = extensions.flatMap { it.sources }
        val languages = preferences.enabledLanguages()
        if (!languages.isSet() && sources.isNotEmpty()) {
            val locale = Locale.getDefault().language
            languages.set(languages.defaultValue() + sources.map { it.lang }.filter { it.startsWith("$locale-") })
        }
        packagesLock.withLock {
            availableSources = sources.associate { it.id to it.toStubSource() }
            // Keep stores distinct even when two maintainers distribute the same package.
            available.value = extensions
            updateStatuses()
        }
        extensions
    }

    private fun AnimeExtension.Installed.candidate(): AnimeExtension.Available? {
        val signer = store?.signingKey
        return available.value.asSequence()
            .filter { it.pkgName == pkgName && (signer == null || it.store.signingKey.equals(signer, true)) }
            .maxByOrNull { it.versionCode }
    }

    private fun updateStatuses() {
        installed.value = installed.value.map { extension ->
            val match = extension.candidate()
            extension.copy(
                hasUpdate = match != null && match.versionCode > extension.versionCode,
                isObsolete = match == null && available.value.any { it.store.indexUrl == extension.store?.indexUrl },
            )
        }
        preferences.animeExtensionUpdatesCount().set(installed.value.count { it.hasUpdate })
    }

    private suspend fun reload(pkgName: String) = packagesLock.withLock {
        val result = try {
            loader.loadExtensionFromPkgName(pkgName)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Could not refresh anime package $pkgName" }
            return@withLock
        }
        if (result == AnimeLoadResult.Error && installed.value.none { it.pkgName == pkgName } &&
            untrusted.value.none { it.pkgName == pkgName }
        ) {
            return@withLock
        }
        val loaded = (result as? AnimeLoadResult.Success)?.extension
        val unsigned = (result as? AnimeLoadResult.Untrusted)?.extension
        installed.value = installed.value.filterNot { it.pkgName == pkgName } + listOfNotNull(loaded)
        untrusted.value = untrusted.value.filterNot { it.pkgName == pkgName } + listOfNotNull(unsigned)
        updateStatuses()
    }

    fun installExtension(extension: AnimeExtension.Available): Flow<InstallStep> =
        installer.downloadAndInstall(extension).onEach {
            if (it == InstallStep.Installed) reload(extension.pkgName)
        }

    fun updateExtension(extension: AnimeExtension.Installed): Flow<InstallStep> =
        extension.candidate()?.takeIf { it.versionCode > extension.versionCode }?.let(::installExtension) ?: emptyFlow()

    fun cancelInstallUpdateExtension(extension: AnimeExtension) = installer.cancelInstall(extension.pkgName)

    fun uninstallExtension(extension: AnimeExtension) {
        val pkg = extension.pkgName
        if (installed.value.none { it.pkgName == pkg } && untrusted.value.none { it.pkgName == pkg }) return
        installer.uninstall(pkg)
        scope.launch { reload(pkg) }
    }

    suspend fun trust(extension: AnimeExtension.Untrusted) {
        if (extension !in untrusted.value) return
        trustExtension.trust(extension.pkgName, extension.versionCode, extension.signatureHash)
        reload(extension.pkgName)
    }
}
