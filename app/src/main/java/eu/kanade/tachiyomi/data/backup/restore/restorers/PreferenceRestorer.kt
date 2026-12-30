package eu.kanade.tachiyomi.data.backup.restore.restorers

import android.content.Context
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.anime.data.library.AnimeLibraryUpdateJob
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionUpdateJob
import eu.kanade.tachiyomi.anime.preferences.AnimePreferenceStore
import eu.kanade.tachiyomi.data.backup.create.BackupCreateJob
import eu.kanade.tachiyomi.data.backup.isAppSetting
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import eu.kanade.tachiyomi.data.backup.models.BooleanPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.FloatPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.IntPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.LongPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.StringSetPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.withPrivateDiscordAccounts
import eu.kanade.tachiyomi.data.backup.normalizeTrackers
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import eu.kanade.tachiyomi.data.backup.scopedPreferences
import eu.kanade.tachiyomi.data.backup.storageDirectoryKeys
import eu.kanade.tachiyomi.data.backup.trackerId
import eu.kanade.tachiyomi.data.backup.trackerSources
import eu.kanade.tachiyomi.data.library.LibraryUpdateJob
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.updater.AppUpdateJob
import eu.kanade.tachiyomi.source.sourcePreferences
import exh.EXHMigrations
import exh.log.xLogE
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.storage.service.StorageManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import tachiyomi.anime.domain.category.interactor.GetCategories as GetAnimeCategories
import tachiyomi.anime.domain.download.service.DownloadPreferences as AnimeDownloadPreferences
import tachiyomi.anime.domain.library.service.LibraryPreferences as AnimeLibraryPreferences

class PreferenceRestorer(
    private val context: Context,
    private val getCategories: GetCategories = Injekt.get(),
    private val preferenceStore: PreferenceStore = Injekt.get(),
    private val getAnimeCategories: () -> GetAnimeCategories = { Injekt.get() },
    private val sourceStore: (String) -> PreferenceStore = { AndroidPreferenceStore(context, sourcePreferences(it)) },
    private val restoreAuth: (Long, () -> Unit) -> Unit = { id, write ->
        Injekt.get<TrackerManager>().reloadAuth(id, write)
    },
    private val accessible: (String) -> Boolean = { StorageManager.directoryAccessible(context, it) },
) {
    internal suspend fun restore(
        backup: Backup,
        options: RestoreOptions,
        scope: RestoreScope = RestoreScope.UNIFIED,
        reschedule: () -> Unit = ::rescheduleJobs,
    ) {
        if (scope != RestoreScope.UNIFIED) {
            if (options.trackerTokens) {
                val scoped = backup.scopedPreferences(scope)
                restoreApp(scoped.backupPreferences, null)
                restoreSource(scoped.backupSourcePreferences)
            }
            return
        }
        val app = options.appSettings && backup.backupPreferences.isNotEmpty()
        val sources = options.sourceSettings && backup.backupSourcePreferences.isNotEmpty()
        if (app) {
            restoreApp(backup.backupPreferences, backup.backupCategories, backup.backupAnimeCategories)
        }
        if (sources) restoreSource(backup.backupSourcePreferences)
        if (app || sources) reschedule()
    }

    internal fun rescheduleJobs() {
        LibraryUpdateJob.setupTask(context)
        AnimeLibraryUpdateJob.setupTask(context)
        BackupCreateJob.setupTask(context)
        AppUpdateJob.setupTask(context)
        AnimeExtensionUpdateJob.setupTask(context)
    }

    suspend fun restoreApp(
        preferences: List<BackupPreference>,
        backupCategories: List<BackupCategory>?,
        backupAnimeCategories: List<BackupCategory>? = null,
    ) {
        // Resolve against the post-merge databases, even if category creation was unchecked.
        val mangaIds = categoryIds(backupCategories) { getCategories.await().associate { it.name to it.id } }
        val animeIds = categoryIds(backupAnimeCategories) { getAnimeCategories().await().associate { it.name to it.id } }
        val settings = preferences.withPrivateDiscordAccounts().mapNotNull { pref ->
            val key = pref.key
            when {
                !isAppSetting(key) -> null
                key in storageDirectoryKeys -> {
                    val uri = (pref.value as? StringPreferenceValue)?.value ?: return@mapNotNull null
                    pref.takeIf { uri.isNotBlank() && runCatching { accessible(uri) }.getOrDefault(false) }
                }
                key in mangaCategoryKeys -> pref.remapCategories(mangaIds)
                key in animeCategoryKeys -> pref.remapCategories(animeIds)
                key == SourcePreferences.PINNED_SOURCES_PREF_KEY && pref.value is StringSetPreferenceValue ->
                    pref.copy(value = StringSetPreferenceValue(EXHMigrations.migrateSourceIds(pref.value.value)))
                else -> pref
            }
        }
        settings.normalizeTrackers(resetExpiry = true).groupBy { trackerId(it.key) }.forEach { (id, prefs) ->
            if (id == null) {
                restorePreferences(prefs, preferenceStore)
            } else {
                restoreAuth(id) { restorePreferences(prefs, preferenceStore) }
            }
        }
    }

    fun restoreSource(preferences: List<BackupSourcePreferences>) {
        preferences.forEach { (key, prefs) ->
            // Never let an archive redirect source settings into the default or another private store.
            if (sourceKey.matches(key)) {
                val id = trackerSources[key]
                val write = { restorePreferences(prefs.filterNot { Preference.isAppState(it.key) }, sourceStore(key)) }
                if (id == null) write() else restoreAuth(id, write)
            }
        }
    }

    private fun restorePreferences(toRestore: List<BackupPreference>, store: PreferenceStore) {
        val prefs = store.getAll()
        toRestore.forEach { (key, value) ->
            try {
                val old = prefs[key]
                when (value) {
                    is IntPreferenceValue -> if (old is Int?) store.getInt(key).set(value.value)
                    is LongPreferenceValue -> if (old is Long?) store.getLong(key).set(value.value)
                    is FloatPreferenceValue -> if (old is Float?) store.getFloat(key).set(value.value)
                    is StringPreferenceValue -> if (old is String?) store.getString(key).set(value.value)
                    is BooleanPreferenceValue -> if (old is Boolean?) store.getBoolean(key).set(value.value)
                    is StringSetPreferenceValue -> if (old is Set<*>?) store.getStringSet(key).set(value.value)
                }
            } catch (e: Exception) {
                xLogE("Failed to restore preference <$key>", e)
            }
        }
    }
}

private val sourceKey = Regex("source_-?[0-9]+")
private val mangaCategoryKeys = LibraryPreferences.categoryPreferenceKeys + DownloadPreferences.categoryPreferenceKeys +
    "discord_rpc_incognito_categories"
private val animeCategoryKeys = (AnimeLibraryPreferences.categoryPreferenceKeys + AnimeDownloadPreferences.categoryPreferenceKeys)
    .mapTo(mutableSetOf()) { AnimePreferenceStore.key(it) }

private suspend fun categoryIds(
    categories: List<BackupCategory>?,
    local: suspend () -> Map<String, Long>,
): Map<Long, Long> {
    if (categories.isNullOrEmpty()) return emptyMap()
    val byName = local()
    return buildMap {
        categories.forEach { category ->
            byName[category.name]?.let { put(category.id, it) }
        }
    }
}

private fun BackupPreference.remapCategories(ids: Map<Long, Long>): BackupPreference? {
    // Always ask (-1) and uncategorized (0) have stable meanings across devices.
    fun remap(id: Long) = if (id == -1L || id == 0L) id else ids[id]
    return when (value) {
        is IntPreferenceValue -> remap(value.value.toLong())?.let { copy(value = IntPreferenceValue(it.toInt())) }
        is StringSetPreferenceValue -> {
            val mapped = value.value.mapNotNullTo(mutableSetOf()) { it.toLongOrNull()?.let(::remap)?.toString() }
            // An explicit empty selection clears the old one. Missing category metadata must
            // never turn an include list into an unrestricted update/download.
            if (mapped.isEmpty() && value.value.isNotEmpty()) null else copy(value = StringSetPreferenceValue(mapped))
        }
        else -> null
    }
}
