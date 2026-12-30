// KMK -->
package eu.kanade.domain.extension.interactor

import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import eu.kanade.tachiyomi.extension.model.Extension
import exh.log.xLogE
import exh.source.MERGED_SOURCE_ID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import tachiyomi.domain.manga.interactor.GetFavorites
import tachiyomi.domain.source.repository.StubSourceRepository
import tachiyomi.source.local.LocalSource
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import tachiyomi.anime.domain.manga.interactor.GetFavorites as GetAnimeFavorites
import tachiyomi.anime.domain.source.repository.StubSourceRepository as AnimeStubSourceRepository

enum class MediaType { MANGA, ANIME }

sealed class InstallableMissingExtension(
    val mediaType: MediaType,
    val pkgName: String,
    val name: String,
    val versionName: String,
    val versionCode: Long,
    matches: Map<Long, String>,
) {
    val matchedSourceIds = matches.keys
    val matchedSourceNames = matches.values.distinct()

    class Manga(val extension: Extension.Available, matches: Map<Long, String>) : InstallableMissingExtension(
        MediaType.MANGA,
        extension.pkgName,
        extension.name,
        extension.versionName,
        extension.versionCode,
        matches,
    )

    class Anime(val extension: AnimeExtension.Available, matches: Map<Long, String>) : InstallableMissingExtension(
        MediaType.ANIME,
        extension.pkgName,
        extension.name,
        extension.versionName,
        extension.versionCode,
        matches,
    )
}

data class UntrustedMissingExtension(
    val mediaType: MediaType,
    val pkgName: String,
    val name: String,
    val versionCode: Long,
    val signatureHash: String,
)

data class UnavailableMissingSource(val mediaType: MediaType, val sourceId: Long, val sourceName: String)

data class MissingExtensionsResult(
    val installable: List<InstallableMissingExtension> = emptyList(),
    val untrusted: List<UntrustedMissingExtension> = emptyList(),
    val unavailable: List<UnavailableMissingSource> = emptyList(),
) {
    val actionableCount get() = installable.size + untrusted.size
}

class GetMissingLibraryExtensions(
    private val manga: ExtensionManager,
    private val anime: AnimeExtensionManager,
    private val favorites: GetFavorites,
    private val animeFavorites: GetAnimeFavorites,
    private val stubs: StubSourceRepository,
    private val animeStubs: AnimeStubSourceRepository,
) {
    fun observe(type: MediaType) = when (type) {
        MediaType.MANGA -> combine(
            manga.availableExtensionsFlow,
            manga.installedExtensionsFlow,
            manga.untrustedExtensionsFlow,
        ) { _, _, _ -> await(RestoreScope.MANGA_ONLY) }
        MediaType.ANIME -> combine(
            anime.availableExtensionsFlow,
            anime.installedExtensionsFlow,
            anime.untrustedExtensionsFlow,
        ) { _, _, _ -> await(RestoreScope.ANIME_ONLY) }
    }.catch { error ->
        this@GetMissingLibraryExtensions.xLogE("Could not check missing extensions", error)
    }.flowOn(Dispatchers.IO)

    suspend fun await(scope: RestoreScope = RestoreScope.UNIFIED): MissingExtensionsResult = withContext(Dispatchers.IO) {
        val candidates = mutableListOf<InstallableMissingExtension>()
        val blocked = mutableListOf<UntrustedMissingExtension>()
        val unavailable = mutableListOf<UnavailableMissingSource>()
        val excluded = setOf(LocalSource.ID, LocalAnimeSource.ID, MERGED_SOURCE_ID)

        // Source IDs can overlap across libraries. Only a matching media type can supply a source.
        if (scope != RestoreScope.ANIME_ONLY) {
            val installed = manga.currentInstalled().flatMap { it.sources }.mapTo(mutableSetOf()) { it.id }
            val ids = favorites.await().map { it.source }.toSet() - excluded - installed
            if (ids.isNotEmpty()) {
                val matches = manga.currentAvailable().mapNotNull { ext ->
                    val sources = ext.sources.filter { it.id in ids }.associate { it.id to it.name }
                    if (sources.isEmpty()) null else InstallableMissingExtension.Manga(ext, sources)
                }.newest()
                candidates += matches
                val packages = matches.mapTo(mutableSetOf()) { it.pkgName }
                manga.currentUntrusted().filter { it.pkgName in packages }.mapTo(blocked) {
                    UntrustedMissingExtension(MediaType.MANGA, it.pkgName, it.name, it.versionCode, it.signatureHash)
                }
                (ids - matches.flatMap { it.matchedSourceIds }.toSet()).mapTo(unavailable) {
                    UnavailableMissingSource(MediaType.MANGA, it, stubs.getStubSource(it)?.name ?: it.toString())
                }
            }
        }
        if (scope != RestoreScope.MANGA_ONLY) {
            anime.isInitialized.first { it }
            val installed = anime.installedExtensionsFlow.value.flatMap { it.sources }.mapTo(mutableSetOf()) { it.id }
            val ids = animeFavorites.await().map { it.source }.toSet() - excluded - installed
            if (ids.isNotEmpty()) {
                val matches = anime.availableExtensionsFlow.value.mapNotNull { ext ->
                    val sources = ext.sources.filter { it.id in ids }.associate { it.id to it.name }
                    if (sources.isEmpty()) null else InstallableMissingExtension.Anime(ext, sources)
                }.newest()
                candidates += matches
                val packages = matches.mapTo(mutableSetOf()) { it.pkgName }
                anime.untrustedExtensionsFlow.value.filter { it.pkgName in packages }.mapTo(blocked) {
                    UntrustedMissingExtension(MediaType.ANIME, it.pkgName, it.name, it.versionCode, it.signatureHash)
                }
                (ids - matches.flatMap { it.matchedSourceIds }.toSet()).mapTo(unavailable) {
                    UnavailableMissingSource(MediaType.ANIME, it, animeStubs.getStubSource(it)?.name ?: it.toString())
                }
            }
        }
        val untrusted = blocked.distinctBy { it.pkgName }
        val packages = untrusted.mapTo(mutableSetOf()) { it.pkgName }
        MissingExtensionsResult(candidates.newest().filterNot { it.pkgName in packages }, untrusted, unavailable)
    }

    private fun List<InstallableMissingExtension>.newest() =
        groupBy { it.pkgName }.values.map { versions -> versions.maxBy { it.versionCode } }
}
// KMK <--
