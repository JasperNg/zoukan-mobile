package eu.kanade.tachiyomi.data.backup

import android.content.Context
import android.net.Uri
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import eu.kanade.tachiyomi.data.track.TrackerManager
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.injectLazy

class BackupFileValidator(
    private val context: Context,
) {
    private val sourceManager: SourceManager by injectLazy()
    private val trackerManager: TrackerManager by injectLazy()

    /**
     * Checks for critical backup file data.
     *
     * @return List of missing sources or missing trackers.
     */
    fun validate(uri: Uri, scope: RestoreScope = RestoreScope.UNIFIED, forRestore: Boolean = true): Results {
        val backup = try {
            BackupDecoder(context).decode(uri, scope)
        } catch (e: Exception) {
            throw IllegalStateException(e)
        }

        val available = backup.availableOptions(scope)
        check(available.canRestore() || (!forRestore && backup.backupExtensions.isNotEmpty())) {
            context.stringResource(KMR.strings.backup_no_matching_data)
        }
        val sources = backup.backupSources.associate { it.sourceId to it.name }
        val missingMangaSources = sources
            .filter { sourceManager.get(it.key) == null }
            .values.map {
                val id = it.toLongOrNull()
                if (id == null) {
                    it
                } else {
                    sourceManager.getOrStub(id).toString()
                }
            }
        val missingAnimeSources = backup.backupAnimeSources
            .filter { AnimeBackupData.sourceManager?.get(it.sourceId) == null }
            .map { it.name.ifBlank { it.sourceId.toString() } }
        val missingSources = (missingMangaSources + missingAnimeSources).distinct().sorted()

        val trackers = backup.backupManga
            .flatMap { it.tracking }
            .map { it.syncId }
            .distinct()
        val missingTrackers = trackers
            .mapNotNull { trackerManager.get(it.toLong()) }
            .filter { !it.isLoggedIn }
            .map { it.name }
            .sorted()

        return Results(missingSources, missingTrackers, available)
    }

    data class Results(
        val missingSources: List<String>,
        val missingTrackers: List<String>,
        val available: RestoreOptions,
    )
}

internal fun Backup.availableOptions(scope: RestoreScope) = RestoreOptions(
    libraryEntries = backupManga.isNotEmpty() || backupAnime.isNotEmpty(),
    categories = backupCategories.isNotEmpty() || backupAnimeCategories.isNotEmpty(),
    appSettings = backupPreferences.isNotEmpty(),
    sourceSettings = backupSourcePreferences.isNotEmpty(),
    extensionStores = backupExtensionStores.isNotEmpty() || backupAnimeExtensionStores.isNotEmpty(),
    customButtons = backupCustomButton.isNotEmpty(),
    savedSearchesFeeds = backupSavedSearches.isNotEmpty() || backupFeeds.isNotEmpty() ||
        backupAnimeSavedSearches.isNotEmpty() || backupAnimeFeeds.isNotEmpty(),
    trackerTokens = backupPreferences.isNotEmpty() || backupSourcePreferences.isNotEmpty(),
).forScope(scope)
