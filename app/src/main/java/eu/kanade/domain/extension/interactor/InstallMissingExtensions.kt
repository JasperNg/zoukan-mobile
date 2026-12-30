// KMK -->
package eu.kanade.domain.extension.interactor

import eu.kanade.domain.anime.extension.interactor.RefreshAnimeExtensionStores
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.InstallStep
import exh.log.xLogE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class MissingInstallProgress(
    val current: Int = 0,
    val total: Int = 0,
    val currentName: String = "",
    val installedCount: Int = 0,
    val failedPackages: List<String> = emptyList(),
    val isRunning: Boolean = false,
)

data class MissingInstallSummary(val installed: Int, val remaining: Int)

class InstallMissingExtensions(
    private val manga: ExtensionManager,
    private val anime: AnimeExtensionManager,
    private val refreshManga: RefreshExtensionStores,
    private val refreshAnime: RefreshAnimeExtensionStores,
    private val resolver: GetMissingLibraryExtensions,
) {
    private val state = MutableStateFlow(MissingInstallProgress())
    val progress = state.asStateFlow()

    suspend fun refresh(scope: RestoreScope, updateMetadata: Boolean = true) = withContext(Dispatchers.IO) {
        if (scope != RestoreScope.ANIME_ONLY) {
            try {
                if (updateMetadata) manga.warnAboutChangedStores(refreshManga())
                manga.findAvailableExtensions()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                xLogE("Could not refresh manga extensions", e)
            }
        }
        if (scope != RestoreScope.MANGA_ONLY) {
            try {
                if (updateMetadata) refreshAnime() else anime.findAvailableExtensions()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                xLogE("Could not refresh anime extensions", e)
            }
        }
    }

    suspend fun afterRestore(scope: RestoreScope): MissingInstallSummary {
        // Read catalogs directly. Refreshing metadata may rename or replace an existing store row.
        refresh(scope, updateMetadata = false)
        val result = resolver.await(scope)
        val installed = install(result.installable).installedCount
        return MissingInstallSummary(installed, result.actionableCount + result.unavailable.size - installed)
    }

    suspend fun install(selected: List<InstallableMissingExtension>): MissingInstallProgress = queue.withLock {
        val items = selected.distinctBy { it.pkgName }
        state.value = MissingInstallProgress(total = items.size, isRunning = true)
        try {
            items.forEachIndexed { index, item ->
                currentCoroutineContext().ensureActive()
                state.update { it.copy(current = index + 1, currentName = item.name) }
                val success = try {
                    val steps = when (item) {
                        is InstallableMissingExtension.Manga -> manga.installExtension(item.extension)
                        is InstallableMissingExtension.Anime -> anime.installExtension(item.extension)
                    }
                    steps.firstOrNull { it.isCompleted() } == InstallStep.Installed
                } catch (e: CancellationException) {
                    if (item is InstallableMissingExtension.Manga) manga.cancelInstallUpdateExtension(item.extension)
                    throw e
                } catch (e: Exception) {
                    xLogE("Failed to install ${item.pkgName}", e)
                    false
                }
                state.update {
                    if (success) {
                        it.copy(installedCount = it.installedCount + 1)
                    } else {
                        it.copy(failedPackages = it.failedPackages + item.pkgName)
                    }
                }
            }
        } finally {
            state.update { it.copy(isRunning = false) }
        }
        state.value
    }

    // Managers delegate to TrustExtension / TrustAnimeExtension and reload the package.
    suspend fun trustUntrusted(item: UntrustedMissingExtension) = withContext(Dispatchers.IO) {
        when (item.mediaType) {
            MediaType.MANGA -> manga.currentUntrusted().firstOrNull {
                it.pkgName == item.pkgName && it.versionCode == item.versionCode && it.signatureHash == item.signatureHash
            }?.let { manga.trust(it) }
            MediaType.ANIME -> anime.untrustedExtensionsFlow.value.firstOrNull {
                it.pkgName == item.pkgName && it.versionCode == item.versionCode && it.signatureHash == item.signatureHash
            }?.let { anime.trust(it) }
        }
        Unit
    }

    private companion object {
        // Dialogs and restore workers have separate progress, but share the system install queue.
        val queue = Mutex()
    }
}
// KMK <--
