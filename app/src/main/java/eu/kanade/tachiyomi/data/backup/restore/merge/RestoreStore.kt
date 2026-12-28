package eu.kanade.tachiyomi.data.backup.restore.merge

import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupCustomButtons
import eu.kanade.tachiyomi.data.backup.models.BackupEpisode
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.BackupFeed
import eu.kanade.tachiyomi.data.backup.models.BackupHistory
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupMergedMangaReference
import eu.kanade.tachiyomi.data.backup.models.BackupSavedSearch
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import exh.EXHMigrations
import tachiyomi.domain.manga.model.Manga

internal data class EntryKey(val source: Long, val url: String)
internal data class LocalEntry(val id: Long, val favorite: Boolean, val notes: String, val parentId: Long? = null)
internal data class Progress(val complete: Boolean, val bookmark: Boolean, val position: Long, val filler: Boolean = false)
internal data class LocalItem(val id: Long, val progress: Progress)
internal data class LocalHistory(val timestamp: Long, val duration: Long)
internal data class LocalTrack(val id: Long, val trackerId: Long, val remoteId: Long, val progress: Double)
internal data class ImportedTrack(
    val trackerId: Long,
    val remoteId: Long,
    val libraryId: Long,
    val title: String,
    val progress: Double,
    val total: Long,
    val status: Long,
    val score: Double,
    val remoteUrl: String,
    val start: Long,
    val finish: Long,
    val private: Boolean,
)

internal data class ImportedItem<I>(val data: I, val url: String, val progress: Progress)

internal class ImportedEntry<E, I>(
    val data: E,
    val key: EntryKey,
    val title: String,
    val favorite: Boolean,
    val notes: String,
    val dateAdded: Long,
    val categories: List<Long>,
    val items: List<ImportedItem<I>>,
    val history: List<BackupHistory>,
    val tracking: List<ImportedTrack>,
    val excludedScanlators: List<String>,
    val references: List<BackupMergedMangaReference>,
    val id: Long? = null,
    val parentId: Long? = null,
)

/** Operations intentionally expose only the columns a restore may change on an existing row. */
internal interface RestoreStore<E, I> {
    fun <T> transaction(block: () -> T): T
    fun categories(): List<BackupCategory>
    fun insertCategory(category: BackupCategory, order: Long): Long
    fun categoryIds(entryId: Long): Set<Long>
    fun linkCategory(entryId: Long, categoryId: Long)
    fun findEntry(key: EntryKey): LocalEntry?
    fun insertEntry(entry: E, key: EntryKey): Long
    fun updateEntry(id: Long, addFavoriteAt: Long? = null, notes: String? = null, parentId: Long? = null)
    fun items(entryId: Long): Map<String, LocalItem>
    fun insertItem(entryId: Long, item: I): Long
    fun advanceItem(id: Long, progress: Progress)
    fun history(entryId: Long): Map<Long, LocalHistory>
    fun addHistory(itemId: Long, timestamp: Long, durationDelta: Long)
    fun tracks(entryId: Long): List<LocalTrack>
    fun insertTrack(entryId: Long, track: ImportedTrack)
    fun advanceTrack(id: Long, progress: Double)
    fun excludedScanlators(entryId: Long): Set<String>
    fun excludeScanlator(entryId: Long, scanlator: String)
    fun references(entryId: Long): Set<EntryKey>
    fun insertReference(entryId: Long, reference: BackupMergedMangaReference, childId: Long?)
    fun searches(): Map<BackupSavedSearch, Long>
    fun insertSearch(search: BackupSavedSearch): Long
    fun feeds(): List<BackupFeed>
    fun insertFeed(source: Long, global: Boolean, searchId: Long?)
    fun stores(): List<BackupExtensionStore>
    fun insertStore(store: BackupExtensionStore)
    fun sources(): Set<Long>
    fun insertSource(source: BackupSource)

    // File-backed custom edits cannot participate in a database transaction.
    suspend fun restoreMetadata(id: Long, entry: E, isNew: Boolean)
}

internal interface AnimeRestoreStore : RestoreStore<BackupAnime, BackupEpisode> {
    fun buttons(): List<BackupCustomButtons>
    fun insertButton(button: BackupCustomButtons)
}

internal typealias MangaRestoreStore = RestoreStore<BackupManga, BackupChapter>

private fun migratedKey(source: Long, url: String): EntryKey {
    val migrated = EXHMigrations.migrateBackupEntry(Manga.create().copy(source = source, url = url))
    return EntryKey(migrated.source, migrated.url)
}

internal fun BackupManga.importEntry() = ImportedEntry(
    data = this,
    key = migratedKey(source, url),
    title = title,
    favorite = favorite,
    notes = notes,
    dateAdded = dateAdded,
    categories = categories,
    items = chapters.map { ImportedItem(it, it.url, Progress(it.read, it.bookmark, it.lastPageRead)) },
    history = history,
    tracking = tracking.map {
        val track = it.getTrackImpl()
        ImportedTrack(
            track.trackerId, track.remoteId, it.libraryId, track.title, track.lastChapterRead, track.totalChapters,
            track.status, track.score, track.remoteUrl, track.startDate, track.finishDate, track.private,
        )
    },
    excludedScanlators = excludedScanlators,
    references = mergedMangaReferences.map {
        val key = migratedKey(it.mangaSourceId, it.mangaUrl)
        it.copy(mangaSourceId = key.source, mangaUrl = key.url)
    },
)

internal fun BackupAnime.importEntry() = ImportedEntry(
    data = this,
    key = EntryKey(source, url),
    title = title,
    favorite = favorite,
    notes = notes,
    dateAdded = dateAdded,
    categories = categories,
    items = episodes.map {
        ImportedItem(it, it.url, Progress(it.seen, it.bookmark, it.lastSecondSeen, it.fillermark || it.fillermarkLegacy))
    },
    history = history,
    tracking = tracking.map {
        ImportedTrack(
            it.syncId.toLong(), it.mediaIdInt.takeIf { id -> id != 0 }?.toLong() ?: it.mediaId, it.libraryId,
            it.title, it.lastEpisodeSeen.toDouble(), it.totalEpisodes.toLong(), it.status.toLong(), it.score.toDouble(),
            it.trackingUrl, it.startedWatchingDate, it.finishedWatchingDate, it.private,
        )
    },
    excludedScanlators = excludedScanlators,
    references = mergedMangaReferences,
    id = id,
    parentId = parentId,
)
