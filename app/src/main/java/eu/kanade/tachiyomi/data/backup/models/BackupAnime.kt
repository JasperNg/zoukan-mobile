package eu.kanade.tachiyomi.data.backup.models

import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import mihon.core.common.extensions.JsonObjectEmptyBytes

/** Both Aniyomi's BackupAnime and Anikku's BackupManga use this wire layout. */
@Serializable
class BackupAnime(
    @ProtoNumber(1) val source: Long,
    @ProtoNumber(2) val url: String,
    @ProtoNumber(3) val title: String = "",
    @ProtoNumber(4) val artist: String? = null,
    @ProtoNumber(5) val author: String? = null,
    @ProtoNumber(6) val description: String? = null,
    @ProtoNumber(7) val genre: List<String> = emptyList(),
    @ProtoNumber(8) val status: Int = 0,
    @ProtoNumber(9) val thumbnailUrl: String? = null,
    @ProtoNumber(13) val dateAdded: Long = 0,
    @ProtoNumber(16) val episodes: List<BackupEpisode> = emptyList(),
    @ProtoNumber(17) val categories: List<Long> = emptyList(),
    @ProtoNumber(18) val tracking: List<BackupAnimeTracking> = emptyList(),
    @ProtoNumber(100) val favorite: Boolean = true,
    @ProtoNumber(101) val episodeFlags: Int = 0,
    @ProtoNumber(103) val viewer_flags: Int = 0,
    @ProtoNumber(104) val history: List<BackupAnimeHistory> = emptyList(),
    @ProtoNumber(105) val updateStrategy: UpdateStrategy = UpdateStrategy.ALWAYS_UPDATE,
    @ProtoNumber(106) val lastModifiedAt: Long = 0,
    @ProtoNumber(107) val favoriteModifiedAt: Long? = null,
    @ProtoNumber(108) val excludedScanlators: List<String> = emptyList(),
    @ProtoNumber(109) val version: Long = 0,
    @ProtoNumber(110) val notes: String = "",
    @ProtoNumber(111) val initialized: Boolean = false,
    @ProtoNumber(112) val memo: ByteArray = JsonObjectEmptyBytes,
    @ProtoNumber(500) val backgroundUrl: String? = null,
    // IDs are local to this file. Resolve the parent by its imported ID before linking a season.
    @ProtoNumber(502) val parentId: Long? = null,
    @ProtoNumber(503) val id: Long? = null,
    @ProtoNumber(504) val seasonFlags: Long = 0,
    @ProtoNumber(505) val seasonNumber: Double = -1.0,
    @ProtoNumber(506) val seasonSourceOrder: Long = 0,
    @ProtoNumber(507) val fetchType: FetchType = FetchType.Episodes,
    @ProtoNumber(600) val mergedMangaReferences: List<BackupMergedMangaReference> = emptyList(),
    @ProtoNumber(602) val customStatus: Int = 0,
    @ProtoNumber(603) val customThumbnailUrl: String? = null,
    @ProtoNumber(800) val customTitle: String? = null,
    @ProtoNumber(801) val customArtist: String? = null,
    @ProtoNumber(802) val customAuthor: String? = null,
    @ProtoNumber(804) val customDescription: String? = null,
    @ProtoNumber(805) val customGenre: List<String>? = null,
)

// The source and history messages are identical in the two formats.
typealias BackupAnimeSource = BackupSource
typealias BackupAnimeHistory = BackupHistory

@Serializable
data class BackupAnimeTracking(
    @ProtoNumber(1) val syncId: Int,
    @EncodeDefault @ProtoNumber(2) val libraryId: Long = 0,
    @ProtoNumber(3) val mediaIdInt: Int = 0,
    @ProtoNumber(4) val trackingUrl: String = "",
    @ProtoNumber(5) val title: String = "",
    @ProtoNumber(6) val lastEpisodeSeen: Float = 0F,
    @ProtoNumber(7) val totalEpisodes: Int = 0,
    @ProtoNumber(8) val score: Float = 0F,
    @ProtoNumber(9) val status: Int = 0,
    @ProtoNumber(10) val startedWatchingDate: Long = 0,
    @ProtoNumber(11) val finishedWatchingDate: Long = 0,
    @ProtoNumber(12) val private: Boolean = false,
    @ProtoNumber(100) val mediaId: Long = 0,
)

@Serializable
class BackupEpisode(
    @ProtoNumber(1) val url: String,
    @ProtoNumber(2) val name: String,
    @ProtoNumber(3) val scanlator: String? = null,
    @ProtoNumber(4) val seen: Boolean = false,
    @ProtoNumber(5) val bookmark: Boolean = false,
    @ProtoNumber(6) val lastSecondSeen: Long = 0,
    @ProtoNumber(7) val dateFetch: Long = 0,
    @ProtoNumber(8) val dateUpload: Long = 0,
    @ProtoNumber(9) val episodeNumber: Float = 0F,
    @ProtoNumber(10) val sourceOrder: Long = 0,
    @ProtoNumber(11) val lastModifiedAt: Long = 0,
    @ProtoNumber(12) val version: Long = 0,
    @ProtoNumber(13) val memo: ByteArray = JsonObjectEmptyBytes,
    @ProtoNumber(15) val fillermarkLegacy: Boolean = false,
    @ProtoNumber(16) val totalSeconds: Long = 0,
    @EncodeDefault @ProtoNumber(501) val fillermark: Boolean = fillermarkLegacy,
    @ProtoNumber(502) val summary: String? = null,
    @ProtoNumber(503) val previewUrl: String? = null,
)

@Serializable
data class BackupCustomButtons(
    @ProtoNumber(1) val name: String,
    @EncodeDefault @ProtoNumber(2) val isFavorite: Boolean = false,
    @EncodeDefault @ProtoNumber(3) val sortIndex: Long = 0,
    @EncodeDefault @ProtoNumber(4) val content: String = "",
    @EncodeDefault @ProtoNumber(5) val longPressContent: String = "",
    @EncodeDefault @ProtoNumber(6) val onStartup: String = "",
)

@Serializable
class BackupExtension(
    @ProtoNumber(1) val pkgName: String,
    @ProtoNumber(2) val apk: ByteArray,
)
