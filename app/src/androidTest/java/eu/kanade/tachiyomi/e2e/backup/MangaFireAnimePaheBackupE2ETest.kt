package eu.kanade.tachiyomi.e2e.backup

import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.kanade.tachiyomi.data.backup.create.BackupScope
import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupEpisode
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import eu.kanade.tachiyomi.data.backup.restore.merge.Progress
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.domain.manga.model.CustomMangaInfo
import java.io.File
import tachiyomi.anime.domain.manga.model.CustomMangaInfo as CustomAnimeInfo

@RunWith(AndroidJUnit4::class)
class MangaFireAnimePaheBackupE2ETest : BackupDeviceFixture() {
    private lateinit var fire: CatalogueSelection
    private lateinit var pahe: CatalogueSelection

    // One request per website and the same three files throughout, even if the rankings change.
    @Test
    fun installedCataloguesRoundTripSplitAndUnifiedBackups() = runBlocking {
        fire = mangaFireTitles()
        pahe = animePaheTitles()
        val mangaCategory = libraries.mangaStore.addCategory(MANGA_CATEGORY)
        val animeCategory = libraries.animeStore.addCategory(ANIME_CATEGORY)
        fire.titles.forEach { libraries.addManga(it.mangaEntry(), mangaCategory) }
        pahe.titles.forEach { libraries.addAnime(it.animeEntry(), animeCategory) }
        assertMangaFire()
        assertAnimePahe()

        val unified = export(BackupScope.UNIFIED)
        val komikku = export(BackupScope.MANGA_ONLY)
        val anikku = export(BackupScope.ANIME_ONLY)
        val firstManga = mangaRow(fire.titles.first())._id
        val firstAnime = animeRow(pahe.titles.first())._id
        editManga(firstManga)
        editAnime(firstAnime)

        // Keep a newer first entry and force a real insertion for the second in each split restore.
        libraries.removeManga(mangaRow(fire.titles.last())._id)
        val untouchedAnime = libraries.animeState()
        restore(komikku, RestoreScope.MANGA_ONLY)
        assertMangaFire(firstManga)
        assertEquals(untouchedAnime, libraries.animeState())

        libraries.removeAnime(animeRow(pahe.titles.last())._id)
        val untouchedManga = libraries.mangaState()
        restore(anikku, RestoreScope.ANIME_ONLY)
        assertAnimePahe(firstAnime)
        assertEquals(untouchedManga, libraries.mangaState())

        libraries.removeManga(mangaRow(fire.titles.last())._id)
        libraries.removeAnime(animeRow(pahe.titles.last())._id)
        restore(unified, RestoreScope.UNIFIED)
        assertMangaFire(firstManga)
        assertAnimePahe(firstAnime)

        // Restore the same dual archive twice, with a different library excluded each time.
        fire.titles.forEach { libraries.removeManga(mangaRow(it)._id) }
        pahe.titles.forEach { libraries.removeAnime(animeRow(it)._id) }
        manga.categoriesQueries.delete(mangaCategory)
        anime.categoriesQueries.delete(animeCategory)
        val withoutAnime = libraries.animeState()
        restore(unified, RestoreScope.MANGA_ONLY)
        assertMangaFire()
        assertEquals(withoutAnime, libraries.animeState())
        assertTrue(animeRows().isEmpty())
        assertTrue(anime.categoriesQueries.getCategories().executeAsList().none { it.name == ANIME_CATEGORY })

        val keptManga = mangaRow(fire.titles.first())._id
        editManga(keptManga)
        libraries.removeManga(mangaRow(fire.titles.last())._id)
        val withoutSecondManga = libraries.mangaState()
        restore(unified, RestoreScope.ANIME_ONLY)
        assertAnimePahe()
        assertEquals(withoutSecondManga, libraries.mangaState())
        assertEquals(listOf(keptManga), mangaRows().map { it._id })
    }

    private suspend fun export(scope: BackupScope): File {
        val file = createBackup(scope)
        val data = decode(file)
        if (scope == BackupScope.ANIME_ONLY) {
            assertTrue(data.backupManga.isEmpty())
        } else {
            val rows = data.backupManga.filter { it.source == fire.source }
            assertTrue(data.backupSources.any { it.sourceId == fire.source })
            for (series in fire.titles) {
                val row = rows.single { it.url == series.url }
                assertEquals(series.title, row.title)
                assertEquals("Reading ${series.title}", row.customTitle)
                assertEquals("MangaFire note", row.notes)
                assertEquals(2, row.chapters.size)
            }
        }
        if (scope == BackupScope.MANGA_ONLY) {
            assertTrue(data.backupAnime.isEmpty())
        } else {
            val rows = data.backupAnime.filter { it.source == pahe.source }
            assertTrue(data.backupAnimeSources.any { it.sourceId == pahe.source })
            for (series in pahe.titles) {
                val row = rows.single { it.url == series.url }
                assertEquals(series.title, row.title)
                assertEquals("Watching ${series.title}", row.customTitle)
                assertEquals("AnimePahe note", row.notes)
                assertEquals(2, row.episodes.size)
            }
        }
        return file
    }

    // Keep progress deterministic without making any reader, stream, or download requests.
    private fun Series.mangaEntry() = BackupManga(
        source = fire.source,
        url = url,
        title = title,
        thumbnailUrl = cover,
        customTitle = "Reading $title",
        notes = "MangaFire note",
        chapters = listOf(
            BackupChapter("$url/chapter-1", "Chapter 1", read = true, bookmark = true, chapterNumber = 1f),
            BackupChapter("$url/chapter-2", "Chapter 2", lastPageRead = 4, chapterNumber = 2f),
        ),
    )

    private fun Series.animeEntry() = BackupAnime(
        source = pahe.source,
        url = url,
        title = title,
        thumbnailUrl = cover,
        customTitle = "Watching $title",
        notes = "AnimePahe note",
        episodes = listOf(
            BackupEpisode("$url/episode-1", "Episode 1", seen = true, fillermark = true, episodeNumber = 1f),
            BackupEpisode("$url/episode-2", "Episode 2", lastSecondSeen = 45, episodeNumber = 2f),
        ),
    )

    private fun editManga(id: Long) {
        libraries.mangaEdits.set(CustomMangaInfo(id, "Local MangaFire title"))
        libraries.mangaStore.updateEntry(id, notes = "Local manga note")
        val chapter = chapters(id).single { it.url.endsWith("/chapter-2") }
        libraries.mangaStore.advanceItem(chapter._id, Progress(true, true, 18))
    }

    private fun editAnime(id: Long) {
        libraries.animeEdits.set(CustomAnimeInfo(id, "Local AnimePahe title"))
        libraries.animeStore.updateEntry(id, notes = "Local anime note")
        val episode = episodes(id).single { it.url.endsWith("/episode-2") }
        libraries.animeStore.advanceItem(episode._id, Progress(true, false, 120, filler = true))
    }

    private fun assertMangaFire(kept: Long? = null) {
        assertEquals(2, mangaRows().size)
        fire.titles.forEachIndexed { index, series ->
            val row = mangaRow(series)
            val edited = index == 0 && kept != null
            if (edited) assertEquals(kept, row._id)
            assertTrue(row.favorite)
            assertEquals(series.title, row.title)
            assertEquals(series.cover, row.thumbnail_url)
            val title = if (edited) "Local MangaFire title" else "Reading ${series.title}"
            assertEquals(title, libraries.mangaEdits.get(row._id)?.title)
            assertEquals(if (edited) "Local manga note" else "MangaFire note", row.notes)
            val category = manga.categoriesQueries.getCategoriesByMangaId(row._id).executeAsOne()
            assertEquals(MANGA_CATEGORY, category.name)
            val items = chapters(row._id)
            assertEquals(2, items.size)
            val first = items.single { it.url == "${series.url}/chapter-1" }
            assertTrue(first.read && first.bookmark)
            val second = items.single { it.url == "${series.url}/chapter-2" }
            assertEquals(edited, second.read)
            assertEquals(edited, second.bookmark)
            assertEquals(if (edited) 18L else 4L, second.last_page_read)
        }
    }

    private fun assertAnimePahe(kept: Long? = null) {
        assertEquals(2, animeRows().size)
        pahe.titles.forEachIndexed { index, series ->
            val row = animeRow(series)
            val edited = index == 0 && kept != null
            if (edited) assertEquals(kept, row._id)
            assertTrue(row.favorite)
            assertEquals(series.title, row.title)
            assertEquals(series.cover, row.thumbnail_url)
            val title = if (edited) "Local AnimePahe title" else "Watching ${series.title}"
            assertEquals(title, libraries.animeEdits.get(row._id)?.title)
            assertEquals(if (edited) "Local anime note" else "AnimePahe note", row.notes)
            val category = anime.categoriesQueries.getCategoriesByAnimeId(row._id).executeAsOne()
            assertEquals(ANIME_CATEGORY, category.name)
            val items = episodes(row._id)
            assertEquals(2, items.size)
            val first = items.single { it.url == "${series.url}/episode-1" }
            assertTrue(first.seen && first.fillermark)
            val second = items.single { it.url == "${series.url}/episode-2" }
            assertEquals(edited, second.seen)
            assertEquals(edited, second.fillermark)
            assertEquals(if (edited) 120L else 45L, second.last_second_seen)
        }
    }

    private fun mangaRows() = manga.mangasQueries.getBySource(fire.source).executeAsList()
        .filter { row -> fire.titles.any { it.url == row.url } }

    private fun animeRows() = anime.animesQueries.getBySource(pahe.source).executeAsList()
        .filter { row -> pahe.titles.any { it.url == row.url } }

    private fun mangaRow(series: Series) = mangaRows().single { it.url == series.url }
    private fun animeRow(series: Series) = animeRows().single { it.url == series.url }
    private fun chapters(id: Long) = manga.chaptersQueries.getChaptersByMangaId(id, 0, 0, 0).executeAsList()
    private fun episodes(id: Long) = anime.episodesQueries.getEpisodesByAnimeId(id, 0, 0, 0).executeAsList()

    private companion object {
        const val MANGA_CATEGORY = "MangaFire E2E"
        const val ANIME_CATEGORY = "AnimePahe E2E"
    }
}
