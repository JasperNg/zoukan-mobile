package eu.kanade.tachiyomi.e2e.backup

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import cafe.adriel.voyager.navigator.Navigator
import eu.kanade.presentation.more.settings.screen.SettingsDataScreen
import eu.kanade.presentation.theme.TachiyomiTheme
import eu.kanade.tachiyomi.data.backup.create.BackupScope
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupFeed
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupSavedSearch
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import eu.kanade.tachiyomi.data.backup.restore.merge.EntryKey
import eu.kanade.tachiyomi.data.backup.restore.merge.Progress
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.manga.model.CustomMangaInfo
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.anime.domain.manga.model.CustomMangaInfo as CustomAnimeInfo

@RunWith(AndroidJUnit4::class)
class BackupRestoreMatrixE2ETest : BackupDeviceFixture() {
    @get:Rule
    val ui = createComposeRule()

    private val mangaSearch = BackupSavedSearch("Manga search", "manga query", "[]", MANGA_SOURCE)
    private val animeSearch = BackupSavedSearch("Anime search", "anime query", "[]", ANIME_SOURCE)
    private val mangaFeed = BackupFeed(MANGA_SOURCE, global = true, savedSearch = mangaSearch)
    private val animeFeed = BackupFeed(ANIME_SOURCE, global = false, savedSearch = animeSearch)

    @Test
    fun settingsExposesSixBackupAndRestoreActions() {
        ui.setContent { TachiyomiTheme { Navigator(SettingsDataScreen) } }
        val list = ui.onNode(hasScrollToIndexAction())
        listOf(
            MR.strings.pref_create_backup,
            KMR.strings.backup_create_manga,
            KMR.strings.backup_create_anime,
            MR.strings.pref_restore_backup,
            KMR.strings.backup_restore_manga,
            KMR.strings.backup_restore_anime,
        ).forEach {
            val action = hasText(app.stringResource(it))
            list.performScrollToNode(action)
            ui.onNode(action).assertIsDisplayed().assertIsEnabled().assertHasClickAction()
        }
    }

    @Test
    fun komikkuMergesMangaWithoutChangingAnime() = runBlocking {
        libraries.seedBoth()
        val untouched = libraries.animeState()
        val originalId = mangaByUrl("/manga/a")._id
        assertEquals(listOf(true, false), chapters(originalId).sortedBy { it.url }.map { it.read })

        restore(komikkuArchive(), RestoreScope.MANGA_ONLY)

        val a = mangaByUrl("/manga/a")
        assertEquals(originalId, a._id)
        assertEquals("Manga A", a.title)
        assertEquals("My Existing Manga", libraries.mangaEdits.get(a._id)?.title)
        assertEquals("Existing manga note", a.notes)
        assertEquals(listOf("ExistingMangaCat", "KomikkuCat"), mangaCategories(a._id))
        val chapters = chapters(a._id)
        assertEquals(2, chapters.size)
        assertTrue(chapters.single { it.url == "/ch/1" }.read)
        val second = chapters.single { it.url == "/ch/2" }
        assertTrue(second.read)
        assertTrue(second.bookmark)
        val b = mangaByUrl("/manga/b")
        assertEquals("Manga B", b.title)
        assertTrue(b.favorite)
        assertEquals(listOf("KomikkuCat"), mangaCategories(b._id))

        val searches = manga.saved_searchQueries.selectBySource(MANGA_SOURCE).executeAsList()
        assertEquals(2, searches.size)
        assertEquals("only in 600", searches.single { it.name == "Standalone manga" }.query)
        val linked = searches.single { it.name == "Komikku search" }
        assertEquals("manga query", linked.query)
        val feed = manga.feed_saved_searchQueries.selectAll().executeAsList().single { it.source == MANGA_SOURCE }
        assertTrue(feed.global)
        assertEquals(linked._id, feed.saved_search)
        assertEquals("Komikku source", manga.sourcesQueries.findOne(MANGA_SOURCE).executeAsOne().name)
        val store = manga.extension_storeQueries.get("https://komikku.invalid/index.pb").executeAsOne()
        assertEquals("komikku", store.name)
        assertEquals(untouched, libraries.animeState())
    }

    @Test
    fun modernAndLegacyAnikkuMergeAnimeWithoutChangingManga() = runBlocking {
        libraries.seedBoth()
        val untouched = libraries.mangaState()
        val originalId = animeByUrl("/anime/x")._id
        assertEquals(listOf(true, false), episodes(originalId).sortedBy { it.url }.map { it.seen })

        restore(anikkuArchive(), RestoreScope.ANIME_ONLY)
        assertEquals(untouched, libraries.mangaState())
        val x = animeByUrl("/anime/x")
        assertEquals(originalId, x._id)
        assertEquals("Anime X", x.title)
        assertEquals("My Existing Anime", libraries.animeEdits.get(x._id)?.title)
        assertEquals("Existing anime note", x.notes)
        assertEquals(listOf("AnikkuCat", "ExistingAnimeCat"), animeCategories(x._id))
        val episodes = episodes(x._id)
        assertEquals(2, episodes.size)
        assertTrue(episodes.single { it.url == "/ep/1" }.seen)
        val second = episodes.single { it.url == "/ep/2" }
        assertTrue(second.seen)
        assertTrue(second.fillermark)
        val y = animeByUrl("/anime/y")
        assertEquals("Anime Y", y.title)
        assertTrue(y.favorite)
        assertEquals(listOf("AnikkuCat"), animeCategories(y._id))

        val searches = anime.saved_searchQueries.selectBySource(ANIME_SOURCE).executeAsList()
        assertEquals(2, searches.size)
        assertEquals("only in 600", searches.single { it.name == "Standalone anime" }.query)
        val linked = searches.single { it.name == "Anikku search" }
        assertEquals("anime query", linked.query)
        val feed = anime.feed_saved_searchQueries.selectAll().executeAsList().single { it.source == ANIME_SOURCE }
        assertFalse(feed.global)
        assertEquals(linked._id, feed.saved_search)
        assertEquals("Anikku source", anime.sourcesQueries.findOne(ANIME_SOURCE).executeAsOne().name)
        val stores = anime.anime_extension_storeQueries
        assertEquals("anikku", stores.get("https://anikku.invalid/repo.json").executeAsOne().name)

        restore(legacyAnikkuArchive(), RestoreScope.ANIME_ONLY)
        val z = anime.animesQueries.getAnimeByUrlAndSource("/anime/z", LEGACY_SOURCE).executeAsOne()
        assertEquals("Anime Legacy Z", z.title)
        assertEquals(listOf("LegacyCat"), animeCategories(z._id))
        assertEquals("Legacy source", anime.sourcesQueries.findOne(LEGACY_SOURCE).executeAsOne().name)
        assertEquals("legacy", stores.get("https://legacy.invalid/repo.json").executeAsOne().name)
        val buttons = anime.custom_buttonsQueries.findAll().executeAsList()
        assertEquals("mp.command('seek 10')", buttons.single { it.name == "Anikku button" }.content)
        assertEquals("mp.command('seek 15')", buttons.single { it.name == "Legacy button" }.content)
        assertEquals(x, anime.animesQueries.getAnimeById(originalId).executeAsOne())
        assertEquals(untouched, libraries.mangaState())
    }

    @Test
    fun dualAniyomiMangaRestoreExcludesAnimeAndItsCategories() = runBlocking {
        val untouched = libraries.animeState()
        restore(dualAniyomiArchive(), RestoreScope.MANGA_ONLY)
        assertEquals(listOf("/manga/c"), manga.mangasQueries.getBySource(MANGA_SOURCE).executeAsList().map { it.url })
        assertEquals(listOf("AniyomiMangaCat"), mangaCategories(mangaByUrl("/manga/c")._id))
        assertNull(anime.animesQueries.getAnimeByUrlAndSource("/anime/z", ANIME_SOURCE).executeAsOneOrNull())
        assertTrue(anime.categoriesQueries.getCategories().executeAsList().none { it.name == "AniyomiAnimeCat" })
        assertEquals(untouched, libraries.animeState())
    }

    @Test
    fun dualAniyomiAnimeRestoreExcludesMangaAndItsCategories() = runBlocking {
        val untouched = libraries.mangaState()
        restore(dualAniyomiArchive(), RestoreScope.ANIME_ONLY)
        assertEquals(listOf("/anime/z"), anime.animesQueries.getBySource(ANIME_SOURCE).executeAsList().map { it.url })
        assertEquals(listOf("AniyomiAnimeCat"), animeCategories(animeByUrl("/anime/z")._id))
        assertNull(manga.mangasQueries.getMangaByUrlAndSource("/manga/c", MANGA_SOURCE).executeAsOneOrNull())
        assertTrue(manga.categoriesQueries.getCategories().executeAsList().none { it.name == "AniyomiMangaCat" })
        assertEquals(untouched, libraries.mangaState())
    }

    @Test
    fun scopedExportsIsolateLibrariesAndUnifiedRestoreIsAdditive() = runBlocking {
        libraries.seedBoth()
        val b = with(libraries.mangaStore) {
            transaction {
                insertFeed(MANGA_SOURCE, mangaFeed.global, insertSearch(mangaSearch))
                insertEntry(BackupManga(MANGA_SOURCE, "/manga/b", "Manga B"), EntryKey(MANGA_SOURCE, "/manga/b"))
            }
        }
        val y = with(libraries.animeStore) {
            transaction {
                insertFeed(ANIME_SOURCE, animeFeed.global, insertSearch(animeSearch))
                insertEntry(BackupAnime(ANIME_SOURCE, "/anime/y", "Anime Y"), EntryKey(ANIME_SOURCE, "/anime/y"))
            }
        }
        val mangaOnly = decode(createBackup(BackupScope.MANGA_ONLY))
        assertMangaExport(mangaOnly)
        assertTrue(mangaOnly.backupAnime.isEmpty())
        assertTrue(mangaOnly.backupAnimeCategories.isEmpty())
        assertTrue(mangaOnly.backupAnimeSources.isEmpty())
        assertTrue(mangaOnly.backupAnimeSavedSearches.isEmpty())
        assertTrue(mangaOnly.backupAnimeFeeds.isEmpty())

        val animeOnly = decode(createBackup(BackupScope.ANIME_ONLY))
        assertAnimeExport(animeOnly)
        assertTrue(animeOnly.backupManga.isEmpty())
        assertTrue(animeOnly.backupCategories.isEmpty())
        assertTrue(animeOnly.backupSources.isEmpty())
        assertTrue(animeOnly.backupSavedSearches.isEmpty())
        assertTrue(animeOnly.backupFeeds.isEmpty())

        val unified = createBackup(BackupScope.UNIFIED)
        val both = decode(unified)
        assertMangaExport(both)
        assertAnimeExport(both)

        // Remove one entry from each library and edit the survivors after export. A no-op restore,
        // database replacement and a destructive merge must all fail different assertions below.
        manga.mangasQueries.deleteById(b)
        anime.animesQueries.deleteById(y)
        manga.saved_searchQueries.deleteById(libraries.mangaStore.searches().getValue(mangaSearch))
        anime.saved_searchQueries.deleteById(libraries.animeStore.searches().getValue(animeSearch))
        assertFalse(mangaFeed in libraries.mangaStore.feeds())
        assertFalse(animeFeed in libraries.animeStore.feeds())
        val a = mangaByUrl("/manga/a")._id
        val x = animeByUrl("/anime/x")._id
        libraries.mangaEdits.set(CustomMangaInfo(a, "Manga edited after export"))
        libraries.animeEdits.set(CustomAnimeInfo(x, "Anime edited after export"))
        libraries.mangaStore.updateEntry(a, notes = "New manga note")
        libraries.animeStore.updateEntry(x, notes = "New anime note")
        val chapter = chapters(a).single { it.url == "/ch/2" }
        val episode = episodes(x).single { it.url == "/ep/2" }
        libraries.mangaStore.advanceItem(chapter._id, Progress(true, true, 12))
        libraries.animeStore.advanceItem(episode._id, Progress(true, false, 42, filler = true))

        restore(unified, RestoreScope.UNIFIED)
        assertEquals(mangaFeed, libraries.mangaStore.feeds().single { it.source == MANGA_SOURCE })
        assertEquals(animeFeed, libraries.animeStore.feeds().single { it.source == ANIME_SOURCE })
        assertEquals("Manga B", mangaByUrl("/manga/b").title)
        assertEquals("Anime Y", animeByUrl("/anime/y").title)
        assertEquals("Manga edited after export", libraries.mangaEdits.get(a)?.title)
        assertEquals("Anime edited after export", libraries.animeEdits.get(x)?.title)
        assertEquals("New manga note", manga.mangasQueries.getMangaById(a).executeAsOne().notes)
        assertEquals("New anime note", anime.animesQueries.getAnimeById(x).executeAsOne().notes)
        val keptChapter = chapters(a).single { it._id == chapter._id }
        assertTrue(keptChapter.read && keptChapter.bookmark)
        assertEquals(12L, keptChapter.last_page_read)
        val keptEpisode = episodes(x).single { it._id == episode._id }
        assertTrue(keptEpisode.seen && keptEpisode.fillermark)
        assertEquals(42L, keptEpisode.last_second_seen)

        val restoredManga = libraries.mangaState()
        val restoredAnime = libraries.animeState()
        restore(unified, RestoreScope.UNIFIED)
        assertEquals(restoredManga, libraries.mangaState())
        assertEquals(restoredAnime, libraries.animeState())
    }

    private fun assertMangaExport(backup: Backup) {
        assertEquals(mangaSearch, backup.backupSavedSearches.single { it.source == MANGA_SOURCE })
        assertEquals(mangaFeed, backup.backupFeeds.single { it.source == MANGA_SOURCE })
        val entries = backup.backupManga.filter { it.source == MANGA_SOURCE }
        assertEquals(listOf("/manga/a", "/manga/b"), entries.map { it.url }.sorted())
        val a = entries.single { it.url == "/manga/a" }
        assertEquals("My Existing Manga", a.customTitle)
        assertEquals("Existing manga note", a.notes)
        assertEquals(listOf(true, false), a.chapters.sortedBy { it.url }.map { it.read })
        val categories = backup.backupCategories.filter { it.order in a.categories }
        assertEquals(listOf("ExistingMangaCat"), categories.map { it.name })
    }

    private fun assertAnimeExport(backup: Backup) {
        assertEquals(animeSearch, backup.backupAnimeSavedSearches.single { it.source == ANIME_SOURCE })
        assertEquals(animeFeed, backup.backupAnimeFeeds.single { it.source == ANIME_SOURCE })
        val entries = backup.backupAnime.filter { it.source == ANIME_SOURCE }
        assertEquals(listOf("/anime/x", "/anime/y"), entries.map { it.url }.sorted())
        val x = entries.single { it.url == "/anime/x" }
        assertEquals("My Existing Anime", x.customTitle)
        assertEquals("Existing anime note", x.notes)
        assertEquals(listOf(true, false), x.episodes.sortedBy { it.url }.map { it.seen })
        val categories = backup.backupAnimeCategories.filter { it.order in x.categories }
        assertEquals(listOf("ExistingAnimeCat"), categories.map { it.name })
    }

    private fun mangaByUrl(url: String) = manga.mangasQueries.getBySource(MANGA_SOURCE)
        .executeAsList().single { it.url == url }

    private fun animeByUrl(url: String) = anime.animesQueries.getBySource(ANIME_SOURCE)
        .executeAsList().single { it.url == url }

    private fun chapters(id: Long) = manga.chaptersQueries.getChaptersByMangaId(id, 0, 0, 0).executeAsList()

    private fun episodes(id: Long) = anime.episodesQueries.getEpisodesByAnimeId(id, 0, 0, 0).executeAsList()

    private fun mangaCategories(id: Long) = manga.categoriesQueries.getCategoriesByMangaId(id)
        .executeAsList().map { it.name }.sorted()

    private fun animeCategories(id: Long) = anime.categoriesQueries.getCategoriesByAnimeId(id)
        .executeAsList().map { it.name }.sorted()
}
