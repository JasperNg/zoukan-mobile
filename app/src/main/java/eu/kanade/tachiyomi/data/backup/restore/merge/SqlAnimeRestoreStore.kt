package eu.kanade.tachiyomi.data.backup.restore.merge

import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupCustomButtons
import eu.kanade.tachiyomi.data.backup.models.BackupEpisode
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.BackupMergedMangaReference
import eu.kanade.tachiyomi.data.backup.models.BackupSavedSearch
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import eu.kanade.tachiyomi.data.backup.models.backupFeedMapper
import eu.kanade.tachiyomi.data.backup.models.backupSavedSearchMapper
import tachiyomi.anime.data.AnimeDatabase
import tachiyomi.anime.domain.manga.model.CustomMangaInfo
import tachiyomi.anime.domain.manga.repository.CustomMangaRepository
import java.util.Date

internal class SqlAnimeRestoreStore(
    private val db: AnimeDatabase,
    private val edits: CustomMangaRepository,
) : AnimeRestoreStore {
    override fun <T> transaction(block: () -> T): T = db.transactionWithResult { block() }

    override fun categories() = db.categoriesQueries.getCategories().executeAsList().map {
        BackupCategory(it.name, it.order, it.id, it.flags, it.hidden != 0L)
    }

    override fun insertCategory(category: BackupCategory, order: Long): Long {
        db.categoriesQueries.insert(category.name, order, category.flags, if (category.hidden) 1 else 0)
        return db.categoriesQueries.selectLastInsertedRowId().executeAsOne()
    }

    override fun categoryIds(entryId: Long) = db.categoriesQueries.getCategoriesByAnimeId(entryId)
        .executeAsList().mapTo(mutableSetOf()) { it.id }

    override fun linkCategory(entryId: Long, categoryId: Long) {
        db.animes_categoriesQueries.insert(entryId, categoryId)
    }

    override fun findEntry(key: EntryKey) = db.animesQueries.getAnimeByUrlAndSource(key.url, key.source)
        .executeAsOneOrNull()?.let { LocalEntry(it._id, it.favorite, it.notes, it.parent_id) }

    override fun insertEntry(entry: BackupAnime, key: EntryKey): Long {
        db.animesQueries.insert(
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
            viewerFlags = entry.viewer_flags.toLong(),
            episodeFlags = entry.episodeFlags.toLong(),
            coverLastModified = 0,
            dateAdded = entry.dateAdded,
            updateStrategy = entry.updateStrategy,
            calculateInterval = 0,
            version = entry.version,
            notes = entry.notes,
            fetchType = entry.fetchType,
            parentId = null,
            seasonFlags = entry.seasonFlags,
            seasonNumber = entry.seasonNumber,
            seasonSourceOrder = entry.seasonSourceOrder,
            backgroundUrl = entry.backgroundUrl,
            backgroundLastModified = 0,
        )
        val id = db.animesQueries.selectLastInsertedRowId().executeAsOne()
        entry.favoriteModifiedAt?.let { db.animesQueries.setFavoriteModifiedAt(it, id) }
        return id
    }

    override fun updateEntry(id: Long, addFavoriteAt: Long?, notes: String?, parentId: Long?) {
        db.animesQueries.update(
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
            episodeFlags = null,
            coverLastModified = null,
            dateAdded = addFavoriteAt,
            updateStrategy = null,
            calculateInterval = null,
            version = null,
            isSyncing = null,
            notes = notes,
            fetchType = null,
            parentId = parentId,
            seasonFlags = null,
            seasonNumber = null,
            seasonSourceOrder = null,
            backgroundUrl = null,
            backgroundLastModified = null,
            animeId = id,
        )
    }

    override fun items(entryId: Long) = db.episodesQueries.getEpisodesByAnimeId(entryId, 0, 0, 0)
        .executeAsList().associate {
            it.url to LocalItem(it._id, Progress(it.seen, it.bookmark, it.last_second_seen, it.fillermark))
        }

    override fun insertItem(entryId: Long, item: BackupEpisode): Long {
        db.episodesQueries.insert(
            animeId = entryId,
            url = item.url,
            name = item.name,
            scanlator = item.scanlator,
            seen = item.seen,
            bookmark = item.bookmark,
            lastSecondSeen = item.lastSecondSeen,
            episodeNumber = item.episodeNumber.toDouble(),
            sourceOrder = item.sourceOrder,
            dateFetch = item.dateFetch,
            dateUpload = item.dateUpload,
            version = item.version,
            fillermark = item.fillermark || item.fillermarkLegacy,
            totalSeconds = item.totalSeconds,
            summary = item.summary,
            previewUrl = item.previewUrl,
        )
        return db.episodesQueries.selectLastInsertedRowId().executeAsOne()
    }

    override fun advanceItem(id: Long, progress: Progress) {
        db.episodesQueries.update(
            animeId = null,
            url = null,
            name = null,
            scanlator = null,
            seen = progress.complete,
            bookmark = progress.bookmark,
            lastSecondSeen = progress.position,
            episodeNumber = null,
            sourceOrder = null,
            dateFetch = null,
            dateUpload = null,
            version = null,
            isSyncing = null,
            fillermark = progress.filler,
            totalSeconds = null,
            summary = null,
            previewUrl = null,
            episodeId = id,
        )
    }

    override fun history(entryId: Long) = db.historyQueries.getHistoryByAnimeId(entryId)
        .executeAsList().associate { it.episode_id to LocalHistory(it.last_seen?.time ?: 0L, it.time_watch) }

    override fun addHistory(itemId: Long, timestamp: Long, durationDelta: Long) {
        db.historyQueries.upsert(itemId, Date(timestamp), durationDelta)
    }

    override fun tracks(entryId: Long) = db.anime_syncQueries.getTracksByAnimeId(entryId).executeAsList().map {
        LocalTrack(it._id, it.sync_id, it.remote_id, it.last_episode_seen)
    }

    override fun insertTrack(entryId: Long, track: ImportedTrack) {
        db.anime_syncQueries.insert(
            entryId, track.trackerId, track.remoteId, track.libraryId, track.title, track.progress, track.total,
            track.status, track.score, track.remoteUrl, track.start, track.finish, track.private,
        )
    }

    override fun advanceTrack(id: Long, progress: Double) {
        db.anime_syncQueries.update(
            animeId = null,
            syncId = null,
            mediaId = null,
            libraryId = null,
            title = null,
            lastEpisodeSeen = progress,
            totalEpisodes = null,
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
        .getExcludedScanlatorsByAnimeId(entryId).executeAsList().toSet()

    override fun excludeScanlator(entryId: Long, scanlator: String) {
        db.excluded_scanlatorsQueries.insert(entryId, scanlator)
    }

    override fun references(entryId: Long) = db.mergedQueries.selectByMergeId(entryId)
        .executeAsList().mapTo(mutableSetOf()) { EntryKey(it.anime_source, it.anime_url) }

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

    override fun stores() = db.anime_extension_storeQueries.getAll(::BackupExtensionStore).executeAsList()

    override fun insertStore(store: BackupExtensionStore) {
        // The merge transaction checked the URL against the existing and newly inserted stores.
        db.anime_extension_storeQueries.upsert(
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

    override fun buttons() = db.custom_buttonsQueries.findAll().executeAsList().map {
        BackupCustomButtons(it.name, it.isFavorite, it.sortIndex, it.content, it.longPressContent, it.onStartup)
    }

    override fun insertButton(button: BackupCustomButtons) {
        db.custom_buttonsQueries.insert(
            button.name,
            button.isFavorite,
            button.sortIndex,
            button.content,
            button.longPressContent,
            button.onStartup,
        )
    }

    override suspend fun restoreMetadata(id: Long, entry: BackupAnime, isNew: Boolean) {
        if (!isNew || edits.get(id) != null) return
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
        if (info != CustomMangaInfo(id, null)) edits.set(info)
    }
}
