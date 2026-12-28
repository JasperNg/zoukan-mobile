package eu.kanade.tachiyomi.data.backup.create

import android.content.Context
import android.net.Uri
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.backup.AnimeBackupData
import eu.kanade.tachiyomi.data.backup.BackupCodec
import eu.kanade.tachiyomi.data.backup.BackupFileValidator
import eu.kanade.tachiyomi.data.backup.create.creators.AnimeBackupCreator
import eu.kanade.tachiyomi.data.backup.create.creators.CategoriesBackupCreator
import eu.kanade.tachiyomi.data.backup.create.creators.ExtensionStoresBackupCreator
import eu.kanade.tachiyomi.data.backup.create.creators.FeedBackupCreator
import eu.kanade.tachiyomi.data.backup.create.creators.MangaBackupCreator
import eu.kanade.tachiyomi.data.backup.create.creators.PreferenceBackupCreator
import eu.kanade.tachiyomi.data.backup.create.creators.SavedSearchBackupCreator
import eu.kanade.tachiyomi.data.backup.create.creators.SourcesBackupCreator
import eu.kanade.tachiyomi.data.backup.create.creators.animeExtensionPackages
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.BackupFeed
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSavedSearch
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.protobuf.ProtoBuf
import logcat.LogPriority
import okio.buffer
import okio.gzip
import okio.sink
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.backup.service.BackupPreferences
import tachiyomi.domain.manga.interactor.GetFavorites
import tachiyomi.domain.manga.interactor.GetMergedManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale

class BackupCreator(
    private val context: Context,
    private val isAutoBackup: Boolean,

    private val parser: ProtoBuf = Injekt.get(),
    private val backupPreferences: BackupPreferences = Injekt.get(),
) {
    private val getFavorites: GetFavorites by injectLazy()
    private val mangaRepository: MangaRepository by injectLazy()
    private val getMergedManga: GetMergedManga by injectLazy()
    private val categoriesBackupCreator by lazy { CategoriesBackupCreator() }
    private val mangaBackupCreator by lazy { MangaBackupCreator() }
    private val preferenceBackupCreator by lazy { PreferenceBackupCreator() }
    private val extensionStoresBackupCreator by lazy { ExtensionStoresBackupCreator() }
    private val sourcesBackupCreator by lazy { SourcesBackupCreator() }
    private val feedBackupCreator by lazy { FeedBackupCreator() }
    private val savedSearchBackupCreator by lazy { SavedSearchBackupCreator() }

    suspend fun backup(uri: Uri, options: BackupOptions, scope: BackupScope = BackupScope.UNIFIED): String {
        var file: UniFile? = null
        try {
            file = if (isAutoBackup) {
                // Get dir of file and create
                val dir = UniFile.fromUri(context, uri)

                // Delete older backups
                dir?.listFiles { _, filename -> FILENAME_REGEX.matches(filename) }
                    .orEmpty()
                    .sortedByDescending { it.name }
                    .drop(MAX_AUTO_BACKUPS - 1)
                    .forEach { it.delete() }

                // Create new file to place backup
                dir?.createFile(getFilename())
            } else {
                UniFile.fromUri(context, uri)
            }

            if (file == null || !file.isFile) {
                throw IllegalStateException(context.stringResource(MR.strings.create_backup_file_error))
            }

            val byteArray = withContext(Dispatchers.IO) {
                BackupCodec(parser).encode(collectBackup(scope, options), scope)
            }
            if (byteArray.isEmpty()) {
                throw IllegalStateException(context.stringResource(MR.strings.empty_backup_error))
            }

            file.openOutputStream()
                .also {
                    // Force overwrite old file
                    (it as? FileOutputStream)?.channel?.truncate(0)
                }
                .sink().gzip().buffer().use {
                    it.write(byteArray)
                }
            val fileUri = file.uri

            // Make sure it's a valid backup file
            BackupFileValidator(context).validate(fileUri, RestoreScope.valueOf(scope.name), forRestore = false)

            if (isAutoBackup) {
                backupPreferences.lastAutoBackupTimestamp.set(Instant.now().toEpochMilli())
            }

            return fileUri.toString()
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            file?.delete()
            throw e
        }
    }

    private suspend fun collectBackup(scope: BackupScope, options: BackupOptions): Backup {
        var backup = Backup()
        if (scope != BackupScope.ANIME_ONLY) {
            val entries = if (options.libraryEntries) {
                val read = if (options.readEntries) mangaRepository.getReadMangaNotInLibrary() else emptyList()
                backupMangas((getFavorites.await() + read + getMergedManga.await()).distinctBy { it.id }, options)
            } else {
                emptyList()
            }
            val searches = backupSavedSearches(options)
            val feeds = backupFeeds(options)
            backup = Backup(
                backupManga = entries,
                backupCategories = backupCategories(options),
                backupSources = sourcesBackupCreator(entries, searches.map { it.source } + feeds.map { it.source }),
                backupExtensionStores = backupExtensionStores(options),
                backupSavedSearches = searches,
                backupFeeds = feeds,
            )
        }
        if (scope != BackupScope.MANGA_ONLY) {
            backup = AnimeBackupData(context).use {
                AnimeBackupCreator(it.database, it.edits).appendTo(backup, options)
            }
            if (options.animeExtensions) {
                backup = backup.copy(backupExtensions = context.animeExtensionPackages())
            }
        }
        if (scope == BackupScope.UNIFIED) {
            val sourcePreferences = if (options.sourceSettings) {
                backupSourcePreferences(options) + preferenceBackupCreator.createAnimeSource(options.privateSettings)
            } else {
                emptyList()
            }
            backup = backup.copy(
                backupPreferences = backupAppPreferences(options),
                backupSourcePreferences = sourcePreferences.distinctBy { it.sourceKey },
            )
        }
        return backup
    }

    suspend fun backupCategories(options: BackupOptions): List<BackupCategory> {
        if (!options.categories) return emptyList()

        return categoriesBackupCreator()
    }

    suspend fun backupMangas(mangas: List<Manga>, options: BackupOptions): List<BackupManga> {
        if (!options.libraryEntries) return emptyList()

        return mangaBackupCreator(mangas, options)
    }

    fun backupSources(mangas: List<BackupManga>): List<BackupSource> {
        return sourcesBackupCreator(mangas)
    }

    internal fun backupAppPreferences(options: BackupOptions): List<BackupPreference> {
        if (!options.appSettings) return emptyList()

        return preferenceBackupCreator.createApp(includePrivatePreferences = options.privateSettings)
    }

    internal suspend fun backupExtensionStores(options: BackupOptions): List<BackupExtensionStore> {
        if (!options.extensionStores) return emptyList()

        return extensionStoresBackupCreator()
    }

    fun backupSourcePreferences(options: BackupOptions): List<BackupSourcePreferences> {
        if (!options.sourceSettings) return emptyList()

        return preferenceBackupCreator.createSource(includePrivatePreferences = options.privateSettings)
    }

    // SY -->
    suspend fun backupSavedSearches(options: BackupOptions): List<BackupSavedSearch> {
        if (!options.savedSearchesFeeds) return emptyList()

        return savedSearchBackupCreator()
    }
    // SY <--

    // KMK -->
    /**
     * Backup global Popular/Latest feeds
     */
    suspend fun backupFeeds(options: BackupOptions): List<BackupFeed> {
        if (!options.savedSearchesFeeds) return emptyList()

        return feedBackupCreator()
    }
    // KMK <--

    companion object {
        private const val MAX_AUTO_BACKUPS: Int = 4
        private val FILENAME_REGEX = """${BuildConfig.APPLICATION_ID}_\d{4}-\d{2}-\d{2}_\d{2}-\d{2}.tachibk""".toRegex()

        fun getFilename(scope: BackupScope = BackupScope.UNIFIED): String {
            val date = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.ENGLISH).format(Date())
            val suffix = when (scope) {
                BackupScope.UNIFIED -> ""
                BackupScope.MANGA_ONLY -> "_manga"
                BackupScope.ANIME_ONLY -> "_anime"
            }
            return "${BuildConfig.APPLICATION_ID}${suffix}_$date.tachibk"
        }
    }
}
