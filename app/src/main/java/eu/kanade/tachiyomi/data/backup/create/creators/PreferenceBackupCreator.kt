package eu.kanade.tachiyomi.data.backup.create.creators

import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.preferenceKey
import eu.kanade.tachiyomi.animesource.utils.preferencesKey
import eu.kanade.tachiyomi.data.backup.AnimeBackupData
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.create.BackupScope
import eu.kanade.tachiyomi.data.backup.isAppSetting
import eu.kanade.tachiyomi.data.backup.isPrivateSetting
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import eu.kanade.tachiyomi.data.backup.models.BooleanPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.FloatPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.IntPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.LongPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.StringSetPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.withPrivateDiscordAccounts
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import eu.kanade.tachiyomi.data.backup.scopedPreferences
import eu.kanade.tachiyomi.data.backup.trackerId
import eu.kanade.tachiyomi.data.backup.trackerSources
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.preferenceKey
import eu.kanade.tachiyomi.source.sourcePreferences
import exh.source.EnhancedHttpSource
import kotlinx.coroutines.flow.first
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import tachiyomi.anime.domain.source.service.SourceManager as AnimeSourceManager

class PreferenceBackupCreator(
    private val sourceManager: SourceManager = Injekt.get(),
    private val preferenceStore: PreferenceStore = Injekt.get(),
    private val animeSources: () -> AnimeSourceManager? = { AnimeBackupData.sourceManager },
    private val readSource: (String) -> Map<String, *> = { sourcePreferences(it).all },
) {
    internal suspend fun appendTo(
        backup: Backup,
        options: BackupOptions,
        scope: BackupScope = BackupScope.UNIFIED,
    ): Backup {
        if (scope != BackupScope.UNIFIED) {
            if (!options.trackerTokens) return backup.copy(backupPreferences = emptyList(), backupSourcePreferences = emptyList())
            return backup.copy(
                backupPreferences = preferenceStore.getAll().filterKeys { trackerId(it) != null }.toBackupPreferences(),
                backupSourcePreferences = if (scope == BackupScope.MANGA_ONLY) {
                    sourceSettings(trackerSources.keys, includePrivate = true)
                } else {
                    emptyList()
                },
            ).scopedPreferences(RestoreScope.valueOf(scope.name))
        }
        val sources = if (options.sourceSettings) {
            sourceManager.isInitialized.first { it }
            val anime = animeSources()
            anime?.isInitialized?.first { it }
            // Both APIs use source_<id>. Include delegated sources and saved settings for
            // library sources whose extensions haven't been reinstalled yet.
            val keys = buildSet {
                addAll(mangaSourceKeys())
                anime?.getAll()?.filterIsInstance<ConfigurableAnimeSource>()?.forEach { add(it.preferenceKey()) }
                // A settings-only export has no library source rows to consult.
                sourceManager.getStubSources().forEach { add(preferencesKey(it.id)) }
                anime?.getStubSources()?.forEach { add(preferencesKey(it.id)) }
                backup.backupSources.forEach { add(preferencesKey(it.sourceId)) }
                backup.backupAnimeSources.forEach { add(preferencesKey(it.sourceId)) }
            }
            sourceSettings(keys, options.privateSettings)
        } else {
            emptyList()
        }
        return backup.copy(
            backupPreferences = if (options.appSettings) createApp(options.privateSettings) else emptyList(),
            backupSourcePreferences = sources,
        )
    }

    fun createApp(includePrivatePreferences: Boolean, includeStateSettings: Boolean = true): List<BackupPreference> {
        return preferenceStore.getAll()
            .filterKeys { isAppSetting(it) && (includeStateSettings || !Preference.isAppState(it)) }
            .toBackupPreferences()
            .withPrivateDiscordAccounts()
            .withPrivatePreferences(includePrivatePreferences)
    }

    private fun mangaSourceKeys() = sourceManager.getAll().mapNotNull {
        when (it) {
            is ConfigurableSource -> it.preferenceKey()
            is EnhancedHttpSource -> preferencesKey(it.id)
            else -> null
        }
    }

    fun createSource(includePrivatePreferences: Boolean) = sourceSettings(mangaSourceKeys(), includePrivatePreferences)

    private fun sourceSettings(keys: Collection<String>, includePrivate: Boolean) = keys.mapNotNull { key ->
        val settings = readSource(key).filterKeys { !Preference.isAppState(it) }
            .toBackupPreferences().withPrivatePreferences(includePrivate)
        if (settings.isEmpty()) null else BackupSourcePreferences(key, settings)
    }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, *>.toBackupPreferences(): List<BackupPreference> {
        return this
            .mapNotNull { (key, value) ->
                when (value) {
                    is Int -> BackupPreference(key, IntPreferenceValue(value))
                    is Long -> BackupPreference(key, LongPreferenceValue(value))
                    is Float -> BackupPreference(key, FloatPreferenceValue(value))
                    is String -> BackupPreference(key, StringPreferenceValue(value))
                    is Boolean -> BackupPreference(key, BooleanPreferenceValue(value))
                    is Set<*> -> (value as? Set<String>)?.let {
                        BackupPreference(key, StringSetPreferenceValue(it))
                    }
                    else -> null
                }
            }
    }

    private fun List<BackupPreference>.withPrivatePreferences(include: Boolean) =
        if (include) {
            this
        } else {
            this.filter { !isPrivateSetting(it.key) }
        }
}
