package eu.kanade.tachiyomi.data.backup.restore.merge

import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupMergedMangaReference
import eu.kanade.tachiyomi.data.backup.models.BackupSavedSearch
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import eu.kanade.tachiyomi.data.backup.models.backupFeedMapper
import eu.kanade.tachiyomi.data.backup.models.backupSavedSearchMapper
import tachiyomi.data.Database
import tachiyomi.data.MemoColumnAdapter
import tachiyomi.domain.manga.model.CustomMangaInfo
import tachiyomi.domain.manga.repository.CustomMangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.Date

internal class SqlMangaRestoreStore(
    private val db: Database = Injekt.get(),
    private val edits: CustomMangaRepository = Injekt.get(),
) : MangaRestoreStore {
    override fun <T> transaction(block: () -> T): T = db.transactionWithResult { block() }

    override fun categories() = db.categoriesQueries.getCategories().executeAsList().map {
        BackupCategory(it.name, it.order, it.id, it.flags, it.hidden != 0L)
    }

    override fun insertCategory(category: BackupCategory, order: Long): Long {
        db.categoriesQueries.insert(category.name, order, category.flags, if (category.hidden) 1 else 0)
        return db.categoriesQueries.selectLastInsertedRowId().executeAsOne()
    }

    override fun categoryIds(entryId: Long) = db.categoriesQueries.getCategoriesByMangaId(entryId)
        .executeAsList().mapTo(mutableSetOf()) { it.id }

    override fun linkCategory(entryId: Long, categoryId: Long) {
        db.mangas_categoriesQueries.insert(entryId, categoryId)
    }

    override fun findEntry(key: EntryKey) = db.mangasQueries.getMangaByUrlAndSource(key.url, key.source)
        .executeAsOneOrNull()?.let { LocalEntry(it._id, it.favorite, it.notes) }

    override fun insertEntry(entry: BackupManga, key: EntryKey): Long {
        db.mangasQueries.insert(
            source = key.source,
            url = key.url,
            artist = entry.artist,
            author = entry.author,
            description = entry.description,
            genre = entry.genre,
            title = entry.title,
            status = entry.status.toLong(),
            thumbnailUrl = entry.thumbnailUrl,
            favorite = entry.favorite,
            lastUpdate = 0,
            nextUpdate = 0,
            initialized = entry.initialized,
            viewerFlags = (entry.viewer_flags ?: entry.viewer).toLong(),
            chapterFlags = entry.chapterFlags.toLong(),
            coverLastModified = 0,
            dateAdded = entry.dateAdded,
            updateStrategy = entry.updateStrategy,
            calculateInterval = 0,
            version = entry.version,
            notes = entry.notes,
            memo = MemoColumnAdapter.decode(entry.memo),
        )
        val id = db.mangasQueries.selectLastInsertedRowId().executeAsOne()
        entry.favoriteModifiedAt?.let { db.mangasQueries.setFavoriteModifiedAt(it, id) }
        return id
    }

    override fun updateEntry(id: Long, addFavoriteAt: Long?, notes: String?, parentId: Long?) {
        db.mangasQueries.update(
            source = null,
            url = null,
            artist = null,
            author = null,
            description = null,
            genre = null,
            title = null,
            status = null,
            thumbnailUrl = null,
            favorite = addFavoriteAt?.let { true },
            lastUpdate = null,
            nextUpdate = null,
            initialized = null,
            viewer = null,
            chapterFlags = null,
            coverLastModified = null,
            dateAdded = addFavoriteAt,
            updateStrategy = null,
            calculateInterval = null,
            version = null,
            isSyncing = null,
            notes = notes,
            memo = null,
            mangaId = id,
        )
    }

    override fun items(entryId: Long) = db.chaptersQueries.getChaptersByMangaId(entryId, 0, 0, 0)
        .executeAsList().associate {
            it.url to LocalItem(it._id, Progress(it.read, it.bookmark, it.last_page_read))
        }

    override fun insertItem(entryId: Long, item: BackupChapter): Long {
        db.chaptersQueries.insert(
            mangaId = entryId,
            url = item.url,
            name = item.name,
            scanlator = item.scanlator,
            read = item.read,
            bookmark = item.bookmark,
            lastPageRead = item.lastPageRead,
            chapterNumber = item.chapterNumber.toDouble(),
            sourceOrder = item.sourceOrder,
            dateFetch = item.dateFetch,
            dateUpload = item.dateUpload,
            version = item.version,
            memo = MemoColumnAdapter.decode(item.memo),
        )
        return db.chaptersQueries.selectLastInsertedRowId().executeAsOne()
    }

    override fun advanceItem(id: Long, progress: Progress) {
        db.chaptersQueries.update(
            mangaId = null,
            url = null,
            name = null,
            scanlator = null,
            read = progress.complete,
            bookmark = progress.bookmark,
            lastPageRead = progress.position,
            chapterNumber = null,
            sourceOrder = null,
            dateFetch = null,
            dateUpload = null,
            version = null,
            isSyncing = null,
            memo = null,
            chapterId = id,
        )
    }

    override fun history(entryId: Long) = db.historyQueries.getHistoryByMangaId(entryId)
        .executeAsList().associate { it.chapter_id to LocalHistory(it.last_read?.time ?: 0L, it.time_read) }

    override fun addHistory(itemId: Long, timestamp: Long, durationDelta: Long) {
        db.historyQueries.upsert(itemId, Date(timestamp), durationDelta)
    }

    override fun tracks(entryId: Long) = db.manga_syncQueries.getTracksByMangaId(entryId).executeAsList().map {
        LocalTrack(it._id, it.sync_id, it.remote_id, it.last_chapter_read)
    }

    override fun insertTrack(entryId: Long, track: ImportedTrack) {
        db.manga_syncQueries.insert(
            entryId, track.trackerId, track.remoteId, track.libraryId, track.title, track.progress, track.total,
            track.status, track.score, track.remoteUrl, track.start, track.finish, track.private,
        )
    }

    override fun advanceTrack(id: Long, progress: Double) {
        db.manga_syncQueries.update(
            mangaId = null,
            syncId = null,
            mediaId = null,
            libraryId = null,
            title = null,
            lastChapterRead = progress,
            totalChapter = null,
            status = null,
            score = null,
            trackingUrl = null,
            startDate = null,
            finishDate = null,
            private = null,
            id = id,
        )
    }

    override fun excludedScanlators(entryId: Long) = db.excluded_scanlatorsQueries
        .getExcludedScanlatorsByMangaId(entryId).executeAsList().toSet()

    override fun excludeScanlator(entryId: Long, scanlator: String) {
        db.excluded_scanlatorsQueries.insert(entryId, scanlator)
    }

    override fun references(entryId: Long) = db.mergedQueries.selectByMergeId(entryId)
        .executeAsList().mapTo(mutableSetOf()) { EntryKey(it.manga_source, it.manga_url) }

    override fun insertReference(entryId: Long, reference: BackupMergedMangaReference, childId: Long?) {
        db.mergedQueries.insert(
            reference.isInfoManga, reference.getChapterUpdates, reference.chapterSortMode.toLong(),
            reference.chapterPriority.toLong(), reference.downloadChapters, entryId, reference.mergeUrl,
            childId, reference.mangaUrl, reference.mangaSourceId,
        )
    }

    override fun searches() = db.saved_searchQueries.selectAll().executeAsList().associate {
        backupSavedSearchMapper(it._id, it.source, it.name, it.query, it.filters_json) to it._id
    }

    override fun insertSearch(search: BackupSavedSearch): Long {
        db.saved_searchQueries.insert(
            search.source,
            search.name,
            search.query.ifBlank { null },
            search.filterList.takeUnless { it == "[]" },
        )
        return db.saved_searchQueries.selectLastInsertedRowId().executeAsOne()
    }

    override fun feeds() = db.feed_saved_searchQueries.selectAllFeedWithSavedSearch(backupFeedMapper).executeAsList()

    override fun insertFeed(source: Long, global: Boolean, searchId: Long?) {
        db.feed_saved_searchQueries.insert(source, searchId, global)
    }

    override fun stores() = db.extension_storeQueries.getAll(::BackupExtensionStore).executeAsList()

    override fun insertStore(store: BackupExtensionStore) {
        // The merge transaction checked the URL against the existing and newly inserted stores.
        db.extension_storeQueries.upsert(
            store.storeUrl,
            store.name,
            store.badgeLabel ?: store.name,
            store.signingKey,
            store.contactWebsite,
            store.contactDiscord,
            store.isLegacy ?: true,
            store.extensionListUrl,
        )
    }

    override fun sources() = db.sourcesQueries.findAll().executeAsList().mapTo(mutableSetOf()) { it._id }

    override fun insertSource(source: BackupSource) {
        db.sourcesQueries.upsert(source.sourceId, "", source.name)
    }

    override suspend fun restoreMetadata(id: Long, entry: BackupManga, isNew: Boolean) {
        entry.flatMetadata?.let { flat ->
            transaction {
                // The regular metadata writer replaces tags and titles. A restore may only add them.
                if (db.search_metadataQueries.selectByMangaId(id).executeAsOneOrNull() == null) {
                    with(flat.searchMetadata) {
                        db.search_metadataQueries.insert(id, uploader, extra, indexedExtra, extraVersion.toLong())
                    }
                }
                val tags = db.search_tagsQueries.selectByMangaId(id).executeAsList()
                    .mapTo(mutableSetOf()) { Triple(it.namespace, it.name, it.type) }
                flat.searchTags.forEach {
                    if (tags.add(Triple(it.namespace, it.name, it.type.toLong()))) {
                        db.search_tagsQueries.insert(id, it.namespace, it.name, it.type.toLong())
                    }
                }
                val titles = db.search_titlesQueries.selectByMangaId(id).executeAsList()
                    .mapTo(mutableSetOf()) { it.title to it.type }
                flat.searchTitles.forEach {
                    if (titles.add(it.title to it.type.toLong())) {
                        db.search_titlesQueries.insert(id, it.title, it.type.toLong())
                    }
                }
            }
        }
        if (!isNew) return
        val info = CustomMangaInfo(
            id = id,
            title = entry.customTitle,
            artist = entry.customArtist,
            author = entry.customAuthor,
            thumbnailUrl = entry.customThumbnailUrl,
            description = entry.customDescription,
            genre = entry.customGenre,
            status = entry.customStatus.takeUnless { it == 0 }?.toLong(),
        )
        if (info != CustomMangaInfo(id, null) && edits.get(id) == null) edits.set(info)
        Injekt.get<UpdateManga>().awaitUpdateFetchInterval(entry.getMangaImpl().copy(id = id))
    }
}
