package eu.kanade.tachiyomi.data.backup.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

/** Before tag 500, 106 was an APK, 107 an anime store and 108 a manga repository. */
@Serializable
data class LegacyBackup(
    @ProtoNumber(1) val backupManga: List<BackupManga> = emptyList(),
    @ProtoNumber(2) val backupCategories: List<BackupCategory> = emptyList(),
    @ProtoNumber(3) val backupAnime: List<BackupAnime> = emptyList(),
    @ProtoNumber(4) val backupAnimeCategories: List<BackupCategory> = emptyList(),
    @ProtoNumber(101) val backupSources: List<BackupSource> = emptyList(),
    @ProtoNumber(103) val backupAnimeSources: List<BackupAnimeSource> = emptyList(),
    @ProtoNumber(104) val backupPreferences: List<BackupPreference> = emptyList(),
    @ProtoNumber(105) val backupSourcePreferences: List<BackupSourcePreferences> = emptyList(),
    @ProtoNumber(106) val backupExtensions: List<BackupExtension> = emptyList(),
    @ProtoNumber(107) val backupAnimeExtensionStores: List<BackupExtensionStore> = emptyList(),
    @ProtoNumber(108) val backupMangaExtensionRepo: List<BackupExtensionStore> = emptyList(),
    @ProtoNumber(109) val backupCustomButton: List<BackupCustomButtons> = emptyList(),
    @ProtoNumber(600) val backupSavedSearches: List<BackupSavedSearch> = emptyList(),
    @ProtoNumber(610) val backupFeeds: List<BackupFeed> = emptyList(),
    // Preserve both search lists on a legacy dual export. Older apps skip unknown fields.
    @ProtoNumber(620) val backupAnimeSavedSearches: List<BackupSavedSearch> = emptyList(),
    @ProtoNumber(630) val backupAnimeFeeds: List<BackupFeed> = emptyList(),
)
