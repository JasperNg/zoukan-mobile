package eu.kanade.tachiyomi.anime.ui.core

import eu.kanade.tachiyomi.anime.ui.history.AnimeHistoryScreenModel
import eu.kanade.tachiyomi.anime.ui.history.HistoryRemoval
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.history.interactor.GetNextChapters
import tachiyomi.anime.domain.history.interactor.RemoveHistory
import tachiyomi.anime.domain.history.repository.HistoryRepository

class AnimeHistoryScreenModelTest {
    @Test
    fun `resume on a partial episode stays on that episode even when it is filtered out`() = runTest {
        val next = mockk<GetNextChapters>()
        AnimeHistoryScreenModel.resumeEpisode(next, 5, 11, seen = false) shouldBe 11L
        coVerify(exactly = 0) { next.await(5L, onlyUnread = false) }
    }

    @Test
    fun `after a watched episode resume advances to the next unseen one or replays the last episode`() = runTest {
        val next = mockk<GetNextChapters>()
        coEvery { next.await(5L, onlyUnread = false) } returns listOf(
            Episode.create().copy(id = 10),
            Episode.create().copy(id = 11, read = true),
            Episode.create().copy(id = 12, read = true),
            Episode.create().copy(id = 13),
            Episode.create().copy(id = 14, read = true),
        )
        AnimeHistoryScreenModel.resumeEpisode(next, 5, 11, seen = true) shouldBe 13L
        AnimeHistoryScreenModel.resumeEpisode(next, 5, 14, seen = true) shouldBe 14L
        AnimeHistoryScreenModel.resumeEpisode(next, 5, 99, seen = true) shouldBe 99L
    }

    @Test
    fun `single episode series and clear all use distinct history operations`() = runTest {
        val repository = mockk<HistoryRepository>(relaxUnitFun = true)
        coEvery { repository.deleteAllHistory() } returns true
        val remove = RemoveHistory(repository)
        AnimeHistoryScreenModel.remove(remove, HistoryRemoval.Episode(11))
        coVerify(exactly = 1) { repository.resetHistory(listOf(11L)) }
        coVerify(exactly = 0) { repository.resetHistoryByMangaIds(any()) }
        AnimeHistoryScreenModel.remove(remove, HistoryRemoval.Series(5))
        coVerify(exactly = 1) { repository.resetHistoryByMangaIds(listOf(5L)) }
        coVerify(exactly = 0) { repository.deleteAllHistory() }
        AnimeHistoryScreenModel.remove(remove, HistoryRemoval.All)
        coVerify(exactly = 1) { repository.deleteAllHistory() }
    }

    @Test
    fun `a failed clear is never reported as successful`() = runTest {
        val repository = mockk<HistoryRepository>()
        coEvery { repository.deleteAllHistory() } returns false
        shouldThrow<IllegalStateException> { AnimeHistoryScreenModel.remove(RemoveHistory(repository), HistoryRemoval.All) }
    }
}
