package eu.kanade.tachiyomi.anime.ui.browse

import eu.kanade.tachiyomi.anime.ui.stats.AnimeStatsScreenModel
import eu.kanade.tachiyomi.animesource.model.SAnime
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.library.model.LibraryManga
import tachiyomi.anime.domain.track.model.Track
import tachiyomi.source.local.entries.anime.LocalAnimeSource

internal class AnimeStatsScreenModelTest {
    @Test
    fun `counts titles once across categories and one tracker link per service per title`() {
        val complete = LibraryManga(
            manga = Anime.create().copy(id = 1L, ogStatus = SAnime.COMPLETED.toLong(), source = LocalAnimeSource.ID),
            categories = listOf(1),
            totalChapters = 12,
            readCount = 12,
            bookmarkCount = 0,
            bookmarkReadCount = 0,
            chapterFlags = 0,
            fillermarkCount = 0,
            latestUpload = 0,
            chapterFetchedAt = 0,
            lastRead = 0,
        )
        val started = complete.copy(
            manga = Anime.create().copy(id = 2, source = 123),
            totalChapters = 26,
            readCount = 3,
        )
        val unstarted = started.copy(manga = started.manga.copy(id = 3), readCount = 0)
        val tracker = mockk<Track> {
            every { trackerId } returns 9L
            every { score } returns 8.0
        }
        val otherTracker = mockk<Track> {
            every { trackerId } returns 12L
            every { score } returns 6.0
        }
        val result = AnimeStatsScreenModel.summarize(
            library = listOf(complete, complete.copy(categories = listOf(2)), started, unstarted),
            tracks = mapOf(
                1L to listOf(tracker, tracker, otherTracker),
                2L to listOf(tracker),
                3L to emptyList(),
                4L to listOf(otherTracker),
            ),
            duration = 9_000_000L,
        )

        result shouldBe AnimeStatsScreenModel.State.Stats(
            titles = 3,
            completed = 1,
            started = 2,
            local = 1,
            watchMillis = 9_000_000,
            episodes = 64,
            seen = 15,
            trackedTitles = 2,
            meanScore = 7.5,
            trackerCounts = mapOf(9L to 2, 12L to 1),
        )
    }
}
