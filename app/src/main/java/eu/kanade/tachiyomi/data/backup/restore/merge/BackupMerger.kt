package eu.kanade.tachiyomi.data.backup.restore.merge

import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupCustomButtons
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.BackupFeed
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupMergedMangaReference
import eu.kanade.tachiyomi.data.backup.models.BackupSavedSearch
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import exh.EXHMigrations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A scoped restore never even opens the other library. Each entry merges in a single transaction. */
internal class BackupMerger(
    private val mangaStore: () -> MangaRestoreStore,
    private val animeStore: () -> AnimeRestoreStore,
    private val onProgress: suspend (String) -> Unit = {},
    private val onError: (String) -> Unit = {},
) {
    suspend fun restore(backup: Backup, scope: RestoreScope, options: RestoreOptions) {
        if (scope != RestoreScope.ANIME_ONLY && backup.hasMangaData()) {
            mangaStore().mergeLibrary(
                options,
                backup.backupCategories,
                backup.backupSources,
                backup.backupManga.asSequence().map { it.source },
                backup.backupExtensionStores,
                backup.backupSavedSearches.map(EXHMigrations::migrateBackupSavedSearch),
                backup.backupFeeds.map(EXHMigrations::migrateBackupFeed),
                backup.backupManga.asSequence().map(BackupManga::importEntry),
            )
        }
        if (scope != RestoreScope.MANGA_ONLY && backup.hasAnimeData()) {
            val store = animeStore()
            store.mergeLibrary(
                options,
                backup.backupAnimeCategories,
                backup.backupAnimeSources,
                backup.backupAnime.asSequence().map { it.source },
                backup.backupAnimeExtensionStores,
                backup.backupAnimeSavedSearches,
                backup.backupAnimeFeeds,
                backup.backupAnime.asSequence().map(BackupAnime::importEntry),
            )
            if (options.customButtons && backup.backupCustomButton.isNotEmpty()) {
                store.transaction { store.mergeButtons(backup.backupCustomButton) }
            }
        }
    }

    private suspend fun <E, I> RestoreStore<E, I>.mergeLibrary(
        options: RestoreOptions,
        categories: List<BackupCategory>,
        sources: List<BackupSource>,
        librarySources: Sequence<Long>,
        stores: List<BackupExtensionStore>,
        searches: List<BackupSavedSearch>,
        feeds: List<BackupFeed>,
        entries: Sequence<ImportedEntry<E, I>>,
    ) {
        currentCoroutineContext().ensureActive()
        val categoryIds = transaction {
            val selectedSources = buildSet {
                if (options.libraryEntries) addAll(librarySources)
                if (options.savedSearchesFeeds) {
                    searches.mapTo(this) { it.source }
                    feeds.mapTo(this) { it.source }
                }
            }
            if (selectedSources.isNotEmpty()) {
                val known = sources().toMutableSet()
                sources.filter { it.sourceId in selectedSources && it.name.isNotBlank() && known.add(it.sourceId) }
                    .forEach(::insertSource)
            }
            if (options.extensionStores && stores.isNotEmpty()) {
                val urls = stores().mapTo(mutableSetOf()) { it.repositoryUrl }
                stores.filter { urls.add(it.repositoryUrl) }.forEach(::insertStore)
            }
            if (options.savedSearchesFeeds && (searches.isNotEmpty() || feeds.isNotEmpty())) {
                mergeSearches(searches, feeds)
            }
            if (options.categories && categories.isNotEmpty()) mergeCategories(categories) else emptyMap()
        }
        if (!options.libraryEntries) return

        // Resolve file-local season IDs and merged children only after all inserts, in any file order.
        val localIds = mutableMapOf<Long, Long>()
        val parents = mutableListOf<Pair<Long, Long>>()
        val references = mutableListOf<Pair<Long, List<BackupMergedMangaReference>>>()
        val names = sources.associate { it.sourceId to it.name }
        for (entry in entries) {
            currentCoroutineContext().ensureActive()
            try {
                // KMK -->
                val (local, isNew) = transaction {
                    mergeEntry(entry, categoryIds, preserveExisting = options.installMissingExtensions)
                }
                // KMK <--
                entry.id?.let { localIds.putIfAbsent(it, local.id) }
                // KMK -->
                if (entry.parentId != null && local.parentId == null && (isNew || !options.installMissingExtensions)) {
                    parents += local.id to entry.parentId
                }
                // KMK <--
                if (entry.references.isNotEmpty()) references += local.id to entry.references
                restoreMetadata(local.id, entry.data, isNew)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val source = names[entry.key.source] ?: entry.key.source.toString()
                onError("${entry.title} [$source]: ${e.message}")
            }
            onProgress(entry.title)
        }
        if (parents.isEmpty() && references.isEmpty()) return
        currentCoroutineContext().ensureActive()
        transaction {
            parents.distinctBy { it.first }.forEach { (child, oldParent) ->
                val parent = localIds[oldParent]
                if (parent != null && parent != child) updateEntry(child, parentId = parent)
            }
            references.forEach { (id, refs) ->
                val existing = references(id).toMutableSet()
                refs.forEach { reference ->
                    val key = EntryKey(reference.mangaSourceId, reference.mangaUrl)
                    if (existing.add(key)) insertReference(id, reference, findEntry(key)?.id)
                }
            }
        }
    }

    private fun <E, I> RestoreStore<E, I>.mergeEntry(
        entry: ImportedEntry<E, I>,
        categoryIds: Map<Long, Long>,
        // KMK -->
        preserveExisting: Boolean,
        // KMK <--
    ): Pair<LocalEntry, Boolean> {
        val existing = findEntry(entry.key)
        val local = if (existing == null) {
            LocalEntry(insertEntry(entry.data, entry.key), entry.favorite, entry.notes)
            // KMK -->
        } else if (preserveExisting) {
            existing
        } else {
            // KMK <--
            val addAt = entry.dateAdded.takeIf { entry.favorite && !existing.favorite }
            val notes = entry.notes.takeIf { existing.notes.isBlank() && it.isNotBlank() }
            if (addAt != null || notes != null) updateEntry(existing.id, addAt, notes)
            existing
        }
        val id = local.id
        if (categoryIds.isNotEmpty() && entry.categories.isNotEmpty()) {
            val linked = categoryIds(id)
            entry.categories.mapNotNull(categoryIds::get).toSet().minus(linked).forEach { linkCategory(id, it) }
        }
        if (entry.excludedScanlators.isNotEmpty()) {
            (entry.excludedScanlators.toSet() - excludedScanlators(id)).forEach { excludeScanlator(id, it) }
        }
        // KMK -->
        val keepProgress = existing != null && preserveExisting
        if (entry.items.isNotEmpty() || entry.history.isNotEmpty()) mergeItems(id, entry, keepProgress)
        if (entry.tracking.isNotEmpty()) mergeTracking(id, entry.tracking, entry.title, keepProgress)
        // KMK <--
        return local to (existing == null)
    }

    // KMK -->
    private fun <E, I> RestoreStore<E, I>.mergeItems(id: Long, entry: ImportedEntry<E, I>, keepProgress: Boolean) {
        // KMK <--
        val byUrl = items(id).toMutableMap()
        for (item in entry.items) {
            val old = byUrl[item.url]
            val incoming = item.progress
            if (old == null) {
                byUrl[item.url] = LocalItem(insertItem(id, item.data), incoming)
                // KMK -->
            } else if (!keepProgress) {
                // KMK <--
                val progress = Progress(
                    complete = old.progress.complete || incoming.complete,
                    bookmark = old.progress.bookmark || incoming.bookmark,
                    position = maxOf(old.progress.position, incoming.position),
                    filler = old.progress.filler || incoming.filler,
                )
                if (progress != old.progress) {
                    advanceItem(old.id, progress)
                    byUrl[item.url] = old.copy(progress = progress)
                }
            }
        }
        if (entry.history.isEmpty()) return
        val existing = history(id)
        for ((url, copies) in entry.history.groupBy { it.url }) {
            val itemId = byUrl[url]?.id ?: continue
            val old = existing[itemId]
            // KMK -->
            if (keepProgress && old != null) continue
            // KMK <--
            val timestamp = maxOf(old?.timestamp ?: 0L, copies.maxOf { it.lastRead })
            val duration = maxOf(old?.duration ?: 0L, copies.maxOf { it.readDuration })
            if (old == null || timestamp > old.timestamp || duration > old.duration) {
                // SQLDelight adds the supplied duration to the existing value.
                addHistory(itemId, timestamp, duration - (old?.duration ?: 0L))
            }
        }
    }

    // KMK -->
    private fun <E, I> RestoreStore<E, I>.mergeTracking(
        id: Long,
        imported: List<ImportedTrack>,
        title: String,
        keepProgress: Boolean,
    ) {
        // KMK <--
        val existing = tracks(id).associateBy { it.trackerId to it.remoteId }
        val services = existing.values.mapTo(mutableSetOf()) { it.trackerId }
        for ((key, copies) in imported.groupBy { it.trackerId to it.remoteId }) {
            val old = existing[key]
            val progress = copies.maxOf { it.progress }
            if (old != null) {
                // KMK -->
                if (!keepProgress && progress > old.progress) advanceTrack(old.id, progress)
                // KMK <--
            } else if (services.add(key.first)) {
                insertTrack(id, copies.first().copy(progress = progress))
            } else {
                // Both schemas have UNIQUE(entry_id, sync_id) ON CONFLICT REPLACE. Inserting here
                // would silently delete the user's different remote link and its status and score.
                onError("$title: tracker ${key.first} already links to another remote entry. Kept the local link.")
            }
        }
    }
}

private fun RestoreStore<*, *>.mergeCategories(imported: List<BackupCategory>): Map<Long, Long> {
    val existing = categories()
    val byName = existing.associate { it.name to it.id }.toMutableMap()
    var next = (existing.maxOfOrNull { it.order } ?: -1L) + 1
    return imported.sortedBy { it.order }.associate { category ->
        category.order to byName.getOrPut(category.name) { insertCategory(category, next++) }
    }
}

private fun BackupSavedSearch.normalized(sourceId: Long = source) = copy(
    source = sourceId,
    query = query.ifBlank { "" },
    filterList = filterList.ifBlank { "[]" },
)

private fun BackupFeed.normalized() = copy(savedSearch = savedSearch?.normalized(source))

private fun RestoreStore<*, *>.mergeSearches(imported: List<BackupSavedSearch>, feeds: List<BackupFeed>) {
    val ids = searches().mapKeys { it.key.normalized() }.toMutableMap()
    fun idOf(search: BackupSavedSearch) = ids.getOrPut(search) { insertSearch(search) }

    imported.forEach { idOf(it.normalized()) }
    val existing = feeds().mapTo(mutableSetOf()) { it.normalized() }
    for (feed in feeds) {
        val normalized = feed.normalized()
        if (existing.add(normalized)) {
            insertFeed(feed.source, feed.global, normalized.savedSearch?.let(::idOf))
        }
    }
}

private fun AnimeRestoreStore.mergeButtons(imported: List<BackupCustomButtons>) {
    val current = buttons()
    val names = current.mapTo(mutableSetOf()) { it.name }
    var next = (current.maxOfOrNull { it.sortIndex } ?: -1L) + 1
    var hasFavorite = current.any { it.isFavorite }
    for (button in imported.sortedBy { it.sortIndex }) {
        if (!names.add(button.name)) continue
        val favorite = button.isFavorite && !hasFavorite
        insertButton(button.copy(sortIndex = next++, isFavorite = favorite))
        hasFavorite = hasFavorite || favorite
    }
}

internal fun Backup.hasMangaData() = backupManga.isNotEmpty() || backupCategories.isNotEmpty() ||
    backupSources.isNotEmpty() || backupExtensionStores.isNotEmpty() || backupSavedSearches.isNotEmpty() ||
    backupFeeds.isNotEmpty()

internal fun Backup.hasAnimeData() = backupAnime.isNotEmpty() || backupAnimeCategories.isNotEmpty() ||
    backupAnimeSources.isNotEmpty() || backupAnimeExtensionStores.isNotEmpty() || backupCustomButton.isNotEmpty() ||
    backupAnimeSavedSearches.isNotEmpty() || backupAnimeFeeds.isNotEmpty()
