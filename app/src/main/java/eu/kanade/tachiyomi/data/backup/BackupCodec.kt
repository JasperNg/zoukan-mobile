package eu.kanade.tachiyomi.data.backup

import eu.kanade.tachiyomi.data.backup.create.BackupScope
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import eu.kanade.tachiyomi.data.backup.models.LegacyBackup
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber

/** The in-memory model has separate search/feed lists, irrespective of the archive's dialect. */
class BackupCodec(private val parser: ProtoBuf = ProtoBuf) {

    fun encode(
        backup: Backup,
        scope: BackupScope,
        legacy: Boolean = false,
        trackerTokens: Boolean = false,
    ): ByteArray {
        val credentials = if (trackerTokens && scope != BackupScope.UNIFIED) {
            backup.scopedPreferences(RestoreScope.valueOf(scope.name))
        } else {
            Backup()
        }
        val selected = when (scope) {
            BackupScope.UNIFIED -> backup.copy(
                isLegacy = false,
                backupExtensionStores = backup.backupExtensionStores.map(BackupExtensionStore::asRepository),
            )
            BackupScope.MANGA_ONLY -> Backup(
                backupPreferences = credentials.backupPreferences,
                backupSourcePreferences = credentials.backupSourcePreferences,
                backupManga = backup.backupManga,
                backupCategories = backup.backupCategories,
                backupSources = backup.backupSources,
                backupExtensionStores = backup.backupExtensionStores,
                backupSavedSearches = backup.backupSavedSearches,
                backupFeeds = backup.backupFeeds,
            )
            BackupScope.ANIME_ONLY -> Backup(
                backupPreferences = credentials.backupPreferences,
                backupAnime = backup.backupAnime,
                backupAnimeCategories = backup.backupAnimeCategories,
                backupAnimeSources = backup.backupAnimeSources,
                backupExtensions = backup.backupExtensions,
                backupAnimeExtensionStores = backup.backupAnimeExtensionStores.map(BackupExtensionStore::asRepository),
                backupCustomButton = backup.backupCustomButton,
                backupSavedSearches = backup.backupAnimeSavedSearches,
                backupFeeds = backup.backupAnimeFeeds,
            )
        }
        if (scope == BackupScope.MANGA_ONLY) return parser.encodeToByteArray(selected)
        if (legacy) {
            return parser.encodeToByteArray(
                LegacyBackup(
                    backupManga = selected.backupManga,
                    backupCategories = selected.backupCategories,
                    backupAnime = selected.backupAnime,
                    backupAnimeCategories = selected.backupAnimeCategories,
                    backupSources = selected.backupSources,
                    backupAnimeSources = selected.backupAnimeSources,
                    backupPreferences = selected.backupPreferences,
                    backupSourcePreferences = selected.backupSourcePreferences,
                    backupExtensions = selected.backupExtensions,
                    backupAnimeExtensionStores = selected.backupAnimeExtensionStores,
                    backupMangaExtensionRepo = selected.backupExtensionStores,
                    backupCustomButton = selected.backupCustomButton,
                    backupSavedSearches = selected.backupSavedSearches,
                    backupFeeds = selected.backupFeeds,
                    backupAnimeSavedSearches = selected.backupAnimeSavedSearches,
                    backupAnimeFeeds = selected.backupAnimeFeeds,
                ),
            )
        }

        // A separate required field keeps the marker out of Komikku and sync messages. Protobuf
        // concatenation merges the two messages, without enabling encodeDefaults for nullable fields.
        val payload = parser.encodeToByteArray(selected)
        return if (payload.isEmpty()) payload else parser.encodeToByteArray(ModernMarker()) + payload
    }

    fun decode(bytes: ByteArray, scope: RestoreScope = RestoreScope.UNIFIED): Backup {
        val fields = parser.decodeFromByteArray<Sections>(bytes)
        val manga = scope != RestoreScope.ANIME_ONLY
        val anime = scope != RestoreScope.MANGA_ONLY
        val shared = scope == RestoreScope.UNIFIED
        val legacy = fields.isLegacy != false && (
            fields.legacyAnime.isNotEmpty() || fields.legacyCategories.isNotEmpty() ||
                fields.legacySources.isNotEmpty() || fields.legacyStores.isNotEmpty() ||
                fields.legacyRepos.isNotEmpty() || fields.legacyButtons.isNotEmpty()
            )
        // Tag 106 is a manga store in Komikku and a binary extension in old Aniyomi.
        // Some dual archives mix legacy anime tags with modern stores. Identify stores by
        // their required signing key without reading the potentially binary second field.
        val tag106 = if (manga) fields.stores else emptyList()
        val (stores, legacyExtensions) = tag106.partition {
            fields.isLegacy == false || parser.decodeFromByteArray<StoreHeader>(it).signingKey != null
        }
        // Searches also contribute source rows when there are no manga entries. In a
        // unified file those rows disambiguate 600/610 from Anikku's anime-only layout.
        val hasManga = fields.manga.isNotEmpty() || fields.sources.isNotEmpty()
        val hasAnime = if (legacy) {
            fields.legacyAnime.isNotEmpty() || fields.legacySources.isNotEmpty()
        } else {
            fields.anime.isNotEmpty() || fields.animeSources.isNotEmpty()
        }
        val anikku = !hasManga && hasAnime && fields.animeSearches.isEmpty() && fields.animeFeeds.isEmpty()
        val mangaSearches = manga && hasManga
        return Backup(
            backupManga = fields.manga.decodeIf(manga),
            backupCategories = fields.categories.decodeIf(manga),
            backupSources = fields.sources.decodeIf(manga),
            backupPreferences = fields.preferences.decodePreferences(shared),
            backupSourcePreferences = when (scope) {
                RestoreScope.UNIFIED -> fields.sourcePreferences.decodeIf(true)
                RestoreScope.ANIME_ONLY -> emptyList()
                RestoreScope.MANGA_ONLY -> fields.sourcePreferences.decodePreferences<SourceSection>(strict = false)
                    .filter { it.sourceKey in trackerSources }
                    .map { BackupSourcePreferences(it.sourceKey, it.prefs.decodePreferences(strict = false)) }
            },
            backupExtensionStores = (stores + fields.legacyRepos).decodeIf(manga),
            backupAnime = (if (legacy) fields.legacyAnime else fields.anime).decodeIf(anime),
            backupAnimeCategories = (if (legacy) fields.legacyCategories else fields.animeCategories).decodeIf(anime),
            backupAnimeSources = (if (legacy) fields.legacySources else fields.animeSources).decodeIf(anime),
            backupExtensions = (fields.extensions + legacyExtensions).decodeIf(anime),
            backupAnimeExtensionStores = (if (legacy) fields.legacyStores else fields.animeStores).decodeIf(anime),
            backupCustomButton = (if (legacy) fields.legacyButtons else fields.buttons).decodeIf(anime),
            backupSavedSearches = fields.searches.decodeIf(mangaSearches),
            backupFeeds = fields.feeds.decodeIf(mangaSearches),
            backupAnimeSavedSearches = (if (anikku) fields.searches else fields.animeSearches).decodeIf(anime),
            backupAnimeFeeds = (if (anikku) fields.feeds else fields.animeFeeds).decodeIf(anime),
        ).scopedPreferences(scope)
    }

    // A foreign app can have unsupported preference types. Keep valid entries in a scoped import.
    private inline fun <reified T> List<ByteArray>.decodePreferences(strict: Boolean): List<T> =
        if (strict) {
            decodeIf(true)
        } else {
            mapNotNull { bytes ->
                try {
                    parser.decodeFromByteArray<T>(bytes)
                } catch (_: IllegalArgumentException) {
                    null
                } catch (_: IndexOutOfBoundsException) {
                    // Truncated length-delimited strings can fail directly in ByteArrayInput.
                    null
                }
            }
        }

    private inline fun <reified T> List<ByteArray>.decodeIf(include: Boolean): List<T> =
        if (include) map { parser.decodeFromByteArray<T>(it) } else emptyList()

    @Serializable
    private class SourceSection(
        @ProtoNumber(1) val sourceKey: String,
        @ProtoNumber(2) val prefs: List<ByteArray> = emptyList(),
    )

    @Serializable
    private class ModernMarker(@Required @ProtoNumber(500) val isLegacy: Boolean = false)

    @Serializable
    private class StoreHeader(@ProtoNumber(5) val signingKey: String? = null)

    // Length-delimited protobuf messages and bytes have the same wire type. Read only the envelope
    // first so an incompatible entry in the other domain cannot derail a scoped restore. This also
    // distinguishes legacy APKs from stores without trying to decode binary APK contents as UTF-8.
    @Serializable
    private class Sections(
        @ProtoNumber(1) val manga: List<ByteArray> = emptyList(),
        @ProtoNumber(2) val categories: List<ByteArray> = emptyList(),
        @ProtoNumber(3) val legacyAnime: List<ByteArray> = emptyList(),
        @ProtoNumber(4) val legacyCategories: List<ByteArray> = emptyList(),
        @ProtoNumber(101) val sources: List<ByteArray> = emptyList(),
        @ProtoNumber(103) val legacySources: List<ByteArray> = emptyList(),
        @ProtoNumber(104) val preferences: List<ByteArray> = emptyList(),
        @ProtoNumber(105) val sourcePreferences: List<ByteArray> = emptyList(),
        @ProtoNumber(106) val stores: List<ByteArray> = emptyList(),
        @ProtoNumber(107) val legacyStores: List<ByteArray> = emptyList(),
        @ProtoNumber(108) val legacyRepos: List<ByteArray> = emptyList(),
        @ProtoNumber(109) val legacyButtons: List<ByteArray> = emptyList(),
        @ProtoNumber(500) val isLegacy: Boolean? = null,
        @ProtoNumber(501) val anime: List<ByteArray> = emptyList(),
        @ProtoNumber(502) val animeCategories: List<ByteArray> = emptyList(),
        @ProtoNumber(503) val animeSources: List<ByteArray> = emptyList(),
        @ProtoNumber(504) val extensions: List<ByteArray> = emptyList(),
        @ProtoNumber(505) val animeStores: List<ByteArray> = emptyList(),
        @ProtoNumber(506) val buttons: List<ByteArray> = emptyList(),
        @ProtoNumber(600) val searches: List<ByteArray> = emptyList(),
        @ProtoNumber(610) val feeds: List<ByteArray> = emptyList(),
        @ProtoNumber(620) val animeSearches: List<ByteArray> = emptyList(),
        @ProtoNumber(630) val animeFeeds: List<ByteArray> = emptyList(),
    )
}
