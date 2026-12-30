package eu.kanade.tachiyomi.e2e.backup

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import eu.kanade.tachiyomi.anime.di.AnimeDatabaseDriver
import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupEpisode
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.restore.merge.EntryKey
import eu.kanade.tachiyomi.data.backup.restore.merge.RestoreStore
import eu.kanade.tachiyomi.data.backup.restore.merge.SqlAnimeRestoreStore
import eu.kanade.tachiyomi.data.backup.restore.merge.SqlMangaRestoreStore
import org.junit.Assert.assertEquals
import tachiyomi.anime.data.AnimeDatabase
import tachiyomi.data.Database
import tachiyomi.domain.manga.model.CustomMangaInfo
import tachiyomi.domain.manga.repository.CustomMangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import tachiyomi.anime.domain.manga.model.CustomMangaInfo as CustomAnimeInfo
import tachiyomi.anime.domain.manga.repository.CustomMangaRepository as CustomAnimeRepository

internal class BackupTestLibraries(context: Context) : AutoCloseable {
    val manga = Injekt.get<Database>()
    val anime = Injekt.get<AnimeDatabase>()
    val mangaEdits = Injekt.get<CustomMangaRepository>()
    val animeEdits = Injekt.get<CustomAnimeRepository>()
    val mangaStore = SqlMangaRestoreStore(manga, mangaEdits)
    val animeStore = SqlAnimeRestoreStore(anime, animeEdits)

    private val fixtureSources = mutableSetOf(MANGA_SOURCE, ANIME_SOURCE, LEGACY_SOURCE)
    // KMK -->
    fun trackSources(ids: Collection<Long>) {
        fixtureSources.addAll(ids)
    }
    // KMK <--
    private val originalManga = readManga()
    private val originalAnime = readAnime()

    // The custom titles live in singleton repositories backed by separate JSON files.
    private val editFiles = listOf("edits.json", "anime-edits.json")
        .map { File(context.getExternalFilesDir(null) ?: context.filesDir, it) }
        .associateWith { if (it.isFile) it.readBytes() else null }

    fun seedBoth() {
        addManga(
            BackupManga(
                MANGA_SOURCE,
                "/manga/a",
                "Manga A",
                notes = "Existing manga note",
                customTitle = "My Existing Manga",
                chapters = listOf(
                    BackupChapter("/ch/1", "Chapter 1", read = true),
                    BackupChapter("/ch/2", "Chapter 2", read = false),
                ),
            ),
            mangaStore.addCategory("ExistingMangaCat"),
        )
        addAnime(
            BackupAnime(
                ANIME_SOURCE,
                "/anime/x",
                "Anime X",
                notes = "Existing anime note",
                customTitle = "My Existing Anime",
                episodes = listOf(
                    BackupEpisode("/ep/1", "Episode 1", seen = true),
                    BackupEpisode("/ep/2", "Episode 2", seen = false),
                ),
            ),
            animeStore.addCategory("ExistingAnimeCat"),
        )
    }

    // Seed the SQL adapters directly, independently of the codec and merger.
    fun addManga(entry: BackupManga, category: Long) {
        fixtureSources += entry.source
        val id = with(mangaStore) {
            transaction {
                val key = EntryKey(entry.source, entry.url)
                check(findEntry(key) == null) { "Existing manga $key" }
                val id = insertEntry(entry, key)
                linkCategory(id, category)
                entry.chapters.forEach { insertItem(id, it) }
                id
            }
        }
        mangaEdits.set(CustomMangaInfo(id, entry.customTitle))
    }

    fun addAnime(entry: BackupAnime, category: Long) {
        fixtureSources += entry.source
        val id = with(animeStore) {
            transaction {
                val key = EntryKey(entry.source, entry.url)
                check(findEntry(key) == null) { "Existing anime $key" }
                val id = insertEntry(entry, key)
                linkCategory(id, category)
                entry.episodes.forEach { insertItem(id, it) }
                id
            }
        }
        animeEdits.set(CustomAnimeInfo(id, entry.customTitle))
    }

    // Remove the repository edit as well as the row. SQLite can reuse IDs after a delete.
    fun removeManga(id: Long) {
        check(id !in originalManga.entries)
        if (mangaEdits.get(id) != null) mangaEdits.set(CustomMangaInfo(id, null))
        manga.mangasQueries.deleteById(id)
    }

    fun removeAnime(id: Long) {
        check(id !in originalAnime.entries)
        if (animeEdits.get(id) != null) animeEdits.set(CustomAnimeInfo(id, null))
        anime.animesQueries.deleteById(id)
    }

    // The app can register unrelated sources in the background. Include the loaded catalogue IDs
    // once known and compare their original rows as well as all library IDs, timestamps and versions.
    private fun LibraryRows.forTestSources() = copy(sources = sources.filterKeys { it in fixtureSources })

    fun mangaState() = readManga().forTestSources()
    fun animeState() = readAnime().forTestSources()

    private fun readManga() = with(manga) {
        val rows = mangasQueries.getAll().executeAsList().associateBy { it._id }
        LibraryRows(
            entries = rows,
            edits = rows.keys.associateWith(mangaEdits::get),
            items = rows.keys.associateWith { chaptersQueries.getChaptersByMangaId(it, 0, 0, 0).executeAsList() },
            links = rows.keys.associateWith { categoriesQueries.getCategoriesByMangaId(it).executeAsList() },
            categories = categoriesQueries.getCategories().executeAsList().associateBy { it.id },
            sources = sourcesQueries.findAll().executeAsList().associateBy { it._id },
            stores = extension_storeQueries.getAll().executeAsList().associateBy { it.index_url },
            searches = saved_searchQueries.selectAll().executeAsList().associateBy { it._id },
            feeds = feed_saved_searchQueries.selectAll().executeAsList().associateBy { it._id },
        )
    }

    private fun readAnime() = with(anime) {
        val rows = animesQueries.getAll().executeAsList().associateBy { it._id }
        LibraryRows(
            entries = rows,
            edits = rows.keys.associateWith(animeEdits::get),
            items = rows.keys.associateWith { episodesQueries.getEpisodesByAnimeId(it, 0, 0, 0).executeAsList() },
            links = rows.keys.associateWith { categoriesQueries.getCategoriesByAnimeId(it).executeAsList() },
            categories = categoriesQueries.getCategories().executeAsList().associateBy { it.id },
            sources = sourcesQueries.findAll().executeAsList().associateBy { it._id },
            stores = anime_extension_storeQueries.getAll().executeAsList().associateBy { it.index_url },
            searches = saved_searchQueries.selectAll().executeAsList().associateBy { it._id },
            feeds = feed_saved_searchQueries.selectAll().executeAsList().associateBy { it._id },
            buttons = custom_buttonsQueries.findAll().executeAsList().associateBy { it._id },
        )
    }

    override fun close() {
        try {
            clearManga()
        } finally {
            try {
                clearAnime()
            } finally {
                // Removing the last manga edit does not remove the file in the manga repository.
                editFiles.forEach { (file, bytes) ->
                    if (bytes == null) {
                        check(!file.exists() || file.delete())
                    } else if (!file.exists() || !file.readBytes().contentEquals(bytes)) {
                        file.writeBytes(bytes)
                    }
                }
            }
        }
        assertEquals("Manga database after cleanup", originalManga.forTestSources(), mangaState())
        assertEquals("Anime database after cleanup", originalAnime.forTestSources(), animeState())
    }

    private fun clearManga() = with(manga) {
        val now = mangaState()
        (now.entries.keys - originalManga.entries.keys).forEach(::removeManga)
        (now.categories.keys - originalManga.categories.keys).forEach(categoriesQueries::delete)
        (now.feeds.keys - originalManga.feeds.keys).forEach(feed_saved_searchQueries::deleteById)
        (now.searches.keys - originalManga.searches.keys).forEach(saved_searchQueries::deleteById)
        (now.stores.keys - originalManga.stores.keys).forEach(extension_storeQueries::delete)
        Injekt.get<SqlDriver>().deleteSources(now.sources.keys - originalManga.sources.keys)
    }

    private fun clearAnime() = with(anime) {
        val now = animeState()
        (now.entries.keys - originalAnime.entries.keys).forEach(::removeAnime)
        (now.categories.keys - originalAnime.categories.keys).forEach(categoriesQueries::delete)
        (now.feeds.keys - originalAnime.feeds.keys).forEach(feed_saved_searchQueries::deleteById)
        (now.searches.keys - originalAnime.searches.keys).forEach(saved_searchQueries::deleteById)
        (now.stores.keys - originalAnime.stores.keys).forEach(anime_extension_storeQueries::delete)
        (now.buttons.keys - originalAnime.buttons.keys).forEach(custom_buttonsQueries::delete)
        Injekt.get<AnimeDatabaseDriver>().driver.deleteSources(now.sources.keys - originalAnime.sources.keys)
    }

    // Both schemas expose only find and upsert queries for sources.
    private fun SqlDriver.deleteSources(ids: Set<Long>) {
        ids.forEach { id -> execute(null, "DELETE FROM sources WHERE _id = ?", 1) { bindLong(0, id) } }
    }

    internal data class LibraryRows(
        val entries: Map<Long, *>,
        val edits: Map<Long, *>,
        val items: Map<Long, *>,
        val links: Map<Long, *>,
        val categories: Map<Long, *>,
        val sources: Map<Long, *>,
        val stores: Map<String, *>,
        val searches: Map<Long, *>,
        val feeds: Map<Long, *>,
        val buttons: Map<Long, *> = emptyMap<Long, Nothing>(),
    )
}

internal fun RestoreStore<*, *>.addCategory(name: String): Long = transaction {
    val existing = categories()
    check(existing.none { it.name == name }) { "Existing category $name" }
    insertCategory(BackupCategory(name), order = (existing.maxOfOrNull { it.order } ?: -1L) + 1)
}
