package eu.kanade.domain.anime.extension.interactor

import android.content.pm.PackageInfo
import androidx.core.content.pm.PackageInfoCompat
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import mihon.domain.extension.anime.model.AnimeExtensionStore
import mihon.domain.extension.anime.model.NO_SIGNING_KEY
import mihon.domain.extension.anime.repository.AnimeExtensionStoreRepository
import tachiyomi.core.common.preference.getAndSet

class TrustAnimeExtension(
    private val repository: AnimeExtensionStoreRepository,
    private val preferences: AnimeSourcePreferences,
) {

    suspend fun stores() = repository.getAll().filter { it.signingKey != NO_SIGNING_KEY && it.signingKey.isNotBlank() }

    suspend fun isTrusted(pkgInfo: PackageInfo, fingerprints: List<String>): Boolean =
        isTrusted(pkgInfo, fingerprints, stores())

    fun isTrusted(pkgInfo: PackageInfo, fingerprints: List<String>, stores: List<AnimeExtensionStore>): Boolean =
        isTrusted(pkgInfo.packageName, PackageInfoCompat.getLongVersionCode(pkgInfo), fingerprints, stores)

    internal fun isTrusted(
        pkgName: String,
        versionCode: Long,
        fingerprints: List<String>,
        stores: List<AnimeExtensionStore>,
    ): Boolean {
        if (fingerprints.isEmpty() || fingerprints.any { it.isBlank() }) return false
        if (stores.any { store ->
                store.signingKey != NO_SIGNING_KEY && fingerprints.any { it.equals(store.signingKey, ignoreCase = true) }
            }
        ) {
            return true
        }
        return "$pkgName:$versionCode:${fingerprints.last()}" in preferences.trustedExtensions().get()
    }

    fun trust(pkgName: String, versionCode: Long, signatureHash: String) {
        preferences.trustedExtensions().getAndSet { exts ->
            // Remove previously trusted versions
            val removed = exts.filterNot { it.startsWith("$pkgName:") }.toMutableSet()

            removed.also { it += "$pkgName:$versionCode:$signatureHash" }
        }
    }

    fun revokeAll() {
        preferences.trustedExtensions().delete()
    }
}
