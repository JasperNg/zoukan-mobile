package eu.kanade.tachiyomi.data.backup.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@Serializable
data class Backup(
    @ProtoNumber(1) val backupManga: List<BackupManga> = emptyList(),
    @ProtoNumber(2) var backupCategories: List<BackupCategory> = emptyList(),
    // @ProtoNumber(100) var backupBrokenSources, legacy source model with non-compliant proto number,
    @ProtoNumber(101) var backupSources: List<BackupSource> = emptyList(),
    @ProtoNumber(104) var backupPreferences: List<BackupPreference> = emptyList(),
    @ProtoNumber(105) var backupSourcePreferences: List<BackupSourcePreferences> = emptyList(),
    @ProtoNumber(106) var backupExtensionStores: List<BackupExtensionStore> = emptyList(),
    // BackupCodec writes the explicit false marker required by Anikku only on modern anime exports.
    @ProtoNumber(500) val isLegacy: Boolean = false,
    @ProtoNumber(501) val backupAnime: List<BackupAnime> = emptyList(),
    @ProtoNumber(502) val backupAnimeCategories: List<BackupCategory> = emptyList(),
    @ProtoNumber(503) val backupAnimeSources: List<BackupAnimeSource> = emptyList(),
    @ProtoNumber(504) val backupExtensions: List<BackupExtension> = emptyList(),
    @ProtoNumber(505) val backupAnimeExtensionStores: List<BackupExtensionStore> = emptyList(),
    @ProtoNumber(506) val backupCustomButton: List<BackupCustomButtons> = emptyList(),
    // Komikku and Anikku both use 600/610. A decoded Backup always keeps these manga-only.
    @ProtoNumber(600) var backupSavedSearches: List<BackupSavedSearch> = emptyList(),
    // KMK -->
    // Global Popular/Latest feeds
    @ProtoNumber(610) var backupFeeds: List<BackupFeed> = emptyList(),
    // KMK <--
    @ProtoNumber(620) val backupAnimeSavedSearches: List<BackupSavedSearch> = emptyList(),
    @ProtoNumber(630) val backupAnimeFeeds: List<BackupFeed> = emptyList(),
)
