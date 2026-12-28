package eu.kanade.tachiyomi.data.backup.restore.merge

import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupCustomButtons
import eu.kanade.tachiyomi.data.backup.models.BackupEpisode
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.BackupFeed
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupMergedMangaReference
import eu.kanade.tachiyomi.data.backup.models.BackupSavedSearch
import eu.kanade.tachiyomi.data.backup.models.BackupSource

internal class FakeMangaStore : FakeRestoreStore<BackupManga, BackupChapter>(
    BackupManga::importEntry,
    { it.customTitle },
    { ImportedItem(it, it.url, Progress(it.read, it.bookmark, it.lastPageRead)) },
)

internal class FakeAnimeStore :
    FakeRestoreStore<BackupAnime, BackupEpisode>(
        BackupAnime::importEntry,
        { it.customTitle },
        { ImportedItem(it, it.url, Progress(it.seen, it.bookmark, it.lastSecondSeen, it.fillermark || it.fillermarkLegacy)) },
    ),
    AnimeRestoreStore {
    val playerButtons = mutableListOf<BackupCustomButtons>()
    override fun buttons() = playerButtons.toList()

    override fun insertButton(button: BackupCustomButtons) {
        check(playerButtons.none { it.name == button.name })
        playerButtons.add(button)
    }
}

/** SQLDelight-like primitives only. All matching, filtering and merging happen in the production merger. */
internal open class FakeRestoreStore<E, I>(
    private val entryOf: (E) -> ImportedEntry<E, I>,
    private val customTitleOf: (E) -> String?,
    private val itemOf: (I) -> ImportedItem<I>,
) : RestoreStore<E, I> {
    class Row<E, I>(val data: E, var entry: LocalEntry, var dateAdded: Long) {
        val categories = mutableSetOf<Long>()
        val items = mutableMapOf<String, LocalItem>()
        val originals = mutableMapOf<String, I>()
        val history = mutableMapOf<Long, LocalHistory>()
        val tracks = mutableMapOf<Long, ImportedTrack>()
        val excluded = mutableSetOf<String>()
        val references = mutableMapOf<EntryKey, Long?>()
        var customTitle: String? = null

        fun historyAt(url: String) = history.getValue(items.getValue(url).id)
    }

    private var nextId = 10L
    var transactions = 0
    val rows = linkedMapOf<EntryKey, Row<E, I>>()
    val categories = mutableListOf<BackupCategory>()
    val savedSearches = mutableMapOf<BackupSavedSearch, Long>()
    val feedRows = mutableListOf<BackupFeed>()
    val extensionStores = mutableListOf<BackupExtensionStore>()
    val sourceNames = mutableMapOf<Long, String>()

    fun row(source: Long, url: String) = rows.getValue(EntryKey(source, url))
    private fun byId(id: Long) = rows.values.single { it.entry.id == id }

    override fun <T> transaction(block: () -> T): T {
        transactions++
        return block()
    }

    override fun categories() = categories.toList()
    override fun insertCategory(category: BackupCategory, order: Long): Long {
        check(categories.none { it.name == category.name })
        val id = nextId++
        categories += BackupCategory(category.name, order, id, category.flags, category.hidden)
        return id
    }

    override fun categoryIds(entryId: Long) = byId(entryId).categories.toSet()
    override fun linkCategory(entryId: Long, categoryId: Long) {
        check(byId(entryId).categories.add(categoryId))
    }

    override fun findEntry(key: EntryKey) = rows[key]?.entry
    override fun insertEntry(entry: E, key: EntryKey): Long {
        check(key !in rows)
        val imported = entryOf(entry)
        val id = nextId++
        rows[key] = Row(entry, LocalEntry(id, imported.favorite, imported.notes), imported.dateAdded)
        return id
    }

    override fun updateEntry(id: Long, addFavoriteAt: Long?, notes: String?, parentId: Long?) {
        val row = byId(id)
        row.entry = row.entry.copy(
            favorite = if (addFavoriteAt != null) true else row.entry.favorite,
            notes = notes ?: row.entry.notes,
            parentId = parentId ?: row.entry.parentId,
        )
        if (addFavoriteAt != null) row.dateAdded = addFavoriteAt
    }

    override fun items(entryId: Long) = byId(entryId).items.toMap()
    override fun insertItem(entryId: Long, item: I): Long {
        val row = byId(entryId)
        val imported = itemOf(item)
        check(imported.url !in row.items)
        val id = nextId++
        row.items[imported.url] = LocalItem(id, imported.progress)
        row.originals[imported.url] = item
        return id
    }

    private fun rowForItem(id: Long) = rows.values.single { row -> row.items.values.any { it.id == id } }

    override fun advanceItem(id: Long, progress: Progress) {
        val items = rowForItem(id).items
        val key = items.entries.single { it.value.id == id }.key
        items[key] = LocalItem(id, progress)
    }

    override fun history(entryId: Long) = byId(entryId).history.toMap()
    override fun addHistory(itemId: Long, timestamp: Long, durationDelta: Long) {
        val history = rowForItem(itemId).history
        val previous = history[itemId]?.duration ?: 0
        history[itemId] = LocalHistory(timestamp, previous + durationDelta)
    }

    override fun tracks(entryId: Long) = byId(entryId).tracks.map { (id, track) ->
        LocalTrack(id, track.trackerId, track.remoteId, track.progress)
    }

    override fun insertTrack(entryId: Long, track: ImportedTrack) {
        val tracks = byId(entryId).tracks
        check(tracks.values.none { it.trackerId == track.trackerId }) { "SQLite would replace this tracker" }
        tracks[nextId++] = track
    }

    override fun advanceTrack(id: Long, progress: Double) {
        val tracks = rows.values.single { id in it.tracks }.tracks
        tracks[id] = tracks.getValue(id).copy(progress = progress)
    }

    override fun excludedScanlators(entryId: Long) = byId(entryId).excluded.toSet()
    override fun excludeScanlator(entryId: Long, scanlator: String) {
        check(byId(entryId).excluded.add(scanlator))
    }

    override fun references(entryId: Long) = byId(entryId).references.keys.toSet()
    override fun insertReference(entryId: Long, reference: BackupMergedMangaReference, childId: Long?) {
        val key = EntryKey(reference.mangaSourceId, reference.mangaUrl)
        val refs = byId(entryId).references
        check(key !in refs)
        refs[key] = childId
    }

    override fun searches() = savedSearches.toMap()
    override fun insertSearch(search: BackupSavedSearch): Long {
        check(search !in savedSearches)
        val id = nextId++
        savedSearches[search] = id
        return id
    }

    override fun feeds() = feedRows.toList()
    override fun insertFeed(source: Long, global: Boolean, searchId: Long?) {
        val search = searchId?.let { id -> savedSearches.entries.single { it.value == id }.key }
        val feed = BackupFeed(source, global, search)
        check(feed !in feedRows)
        feedRows += feed
    }

    override fun stores() = extensionStores.toList()
    override fun insertStore(store: BackupExtensionStore) {
        check(extensionStores.none { it.storeUrl == store.storeUrl })
        extensionStores += store
    }

    override fun sources() = sourceNames.keys.toSet()
    override fun insertSource(source: BackupSource) {
        check(source.sourceId !in sourceNames)
        sourceNames[source.sourceId] = source.name
    }

    override suspend fun restoreMetadata(id: Long, entry: E, isNew: Boolean) {
        if (isNew) byId(id).customTitle = customTitleOf(entry)
    }
}
