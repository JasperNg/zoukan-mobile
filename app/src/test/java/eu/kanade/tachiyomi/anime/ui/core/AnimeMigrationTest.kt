package eu.kanade.tachiyomi.anime.ui.core

import eu.kanade.tachiyomi.anime.ui.detail.AnimeMigration
import eu.kanade.tachiyomi.anime.ui.detail.MigrationPart
import io.kotest.assertions.throwables.shouldThrow
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.anime.data.AnimeDatabase
import tachiyomi.anime.data.AnimeDatabaseHandler
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.category.interactor.GetCategories
import tachiyomi.anime.domain.category.model.Category
import tachiyomi.anime.domain.chapter.repository.ChapterRepository
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.episode.model.EpisodeUpdate
import tachiyomi.anime.domain.manga.model.AnimeUpdate
import tachiyomi.anime.domain.manga.repository.MangaRepository
import tachiyomi.anime.domain.track.model.Track
import tachiyomi.anime.domain.track.repository.TrackRepository
import java.io.IOException

class AnimeMigrationTest {
    private val previous = Anime.create().copy(id = 1)
    private val target = Anime.create().copy(id = 2, notes = "Destination notes")
    private val handler = mockk<AnimeDatabaseHandler> {
        coEvery { await<Unit>(true, any()) } coAnswers {
            val transaction = secondArg<suspend AnimeDatabase.() -> Unit>()
            transaction(mockk())
        }
    }
    private val anime = mockk<MangaRepository>(relaxUnitFun = true) {
        coEvery { getMangaById(1) } returns mockk {
            every { favorite } returns true
            every { id } returns 1L
            every { dateAdded } returns 90L
            every { chapterFlags } returns 5L
            every { seasonFlags } returns 2L
            every { notes } returns "Previous notes"
        }
        coEvery { getMangaById(2) } returns target
        coEvery { updateAll(any()) } returns true
    }
    private val episodes = mockk<ChapterRepository>(relaxUnitFun = true) {
        coEvery { getChapterByMangaId(1) } returns listOf(Episode.create().copy(id = 10, chapterNumber = 1.0, read = true))
        coEvery { getChapterByMangaId(2) } returns listOf(Episode.create().copy(id = 20, chapterNumber = 1.0))
    }
    private val categories = mockk<GetCategories> {
        coEvery { await(1) } returns listOf(Category(4, "Hidden", 1, 0, true), Category(3, "Watch", 2, 0, false))
        coEvery { await(2) } returns listOf(Category(3, "Watch", 2, 0, false))
    }
    private val linked = Track(3, 1, 2, 14, 5, "Title", 2.0, 12, 1, 8.0, "/anime/14", 0, 0, false)
    private val tracks = mockk<TrackRepository>(relaxUnitFun = true) {
        coEvery { getTracksByMangaId(1) } returns listOf(linked, linked.copy(trackerId = 3))
        coEvery { getTracksByMangaId(2) } returns listOf(linked.copy(mangaId = 2, trackerId = 3, remoteId = 91))
    }
    private val migration = AnimeMigration(handler, anime, episodes, mockk(), mockk(), categories, tracks)
    private val added = AnimeUpdate(id = 2, favorite = true, dateAdded = 90, chapterFlags = 5, seasonFlags = 2)

    @Test
    fun `copy preserves existing notes and tracker links and unions hidden categories`() = runTest {
        migration.migrate(previous, target, replace = false, MigrationPart.entries.toSet(), mockk())
        coVerify { handler.await<Unit>(true, any()) }
        coVerify { episodes.updateAll(listOf(EpisodeUpdate(id = 20, read = true, lastPageRead = 0))) }
        coVerify { anime.setMangaCategories(2, listOf(3L, 4L)) }
        coVerify { tracks.insertAll(listOf(linked.copy(id = 0, mangaId = 2))) }
        coVerify { anime.updateAll(listOf(added)) }
    }

    @Test
    fun `moving updates both library entries together and respects omitted data`() = runTest {
        migration.migrate(previous, target, replace = true, emptySet(), mockk())
        coVerify { anime.updateAll(listOf(added, AnimeUpdate(id = 1, favorite = false, dateAdded = 0))) }
        coVerify(exactly = 0) { episodes.updateAll(any()) }
        coVerify(exactly = 0) { anime.setMangaCategories(any(), any()) }
        coVerify(exactly = 0) { tracks.insertAll(any()) }
    }

    @Test
    fun `a failed episode copy aborts before unfavoriting the original entry`() = runTest {
        coEvery { episodes.updateAll(any()) } throws IOException("storage unavailable")
        shouldThrow<IOException> {
            migration.migrate(previous, target, replace = true, setOf(MigrationPart.Episodes), mockk())
        }
        coVerify(exactly = 0) { anime.updateAll(any()) }
    }
}
