package tachiyomi.anime.data

import aniyomi.domain.anime.SeasonAnime
import eu.kanade.tachiyomi.animesource.model.FetchType
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.chapter.repository.ChapterRepository
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.manga.interactor.GetLibraryManga
import tachiyomi.anime.domain.manga.interactor.GetMangaWithChaptersAndSeasons
import tachiyomi.anime.domain.manga.repository.MangaRepository

@OptIn(ExperimentalCoroutinesApi::class)
class AnimeLoadingTest {
    private val anime = mockk<MangaRepository>()
    private val chapters = mockk<ChapterRepository>()

    @Test
    fun `detail keeps one title subscription and switches only the active list`() = runTest {
        val title = MutableStateFlow(Anime.create().copy(id = 5, fetchType = FetchType.Episodes))
        val episodes = MutableStateFlow(listOf(Episode.create().copy(mangaId = 5)))
        val seasons = MutableStateFlow(listOf(mockk<SeasonAnime>()))
        var starts = 0
        coEvery { anime.getMangaByIdAsFlow(5) } returns title.onStart { starts++ }
        coEvery { chapters.getChapterByMangaIdAsFlow(5, true) } returns episodes
        every { anime.getAnimeSeasonsByIdAsFlow(5) } returns seasons
        val results = mutableListOf<Triple<Anime, List<Episode>, List<SeasonAnime>>>()
        GetMangaWithChaptersAndSeasons(anime, chapters).subscribe(5, applyFilter = true)
            .onEach { results.add(it) }
            .launchIn(backgroundScope)
        runCurrent()
        results.single() shouldBe Triple(title.value, episodes.value, emptyList<SeasonAnime>())
        verify(exactly = 0) { anime.getAnimeSeasonsByIdAsFlow(5) }

        title.value = title.value.copy(ogTitle = "Updated")
        runCurrent()
        results.last().first.ogTitle shouldBe "Updated"
        coVerify(exactly = 1) { chapters.getChapterByMangaIdAsFlow(5, true) }

        title.value = title.value.copy(fetchType = FetchType.Seasons)
        runCurrent()
        episodes.subscriptionCount.value shouldBe 0
        seasons.subscriptionCount.value shouldBe 1
        results.last() shouldBe Triple(title.value, emptyList<Episode>(), seasons.value)
        results.size shouldBe 3
        starts shouldBe 1
    }

    @Test
    fun `season detail never requests episodes`() = runTest {
        val title = Anime.create().copy(id = 8, fetchType = FetchType.Seasons)
        coEvery { anime.getMangaByIdAsFlow(8) } returns MutableStateFlow(title)
        every { anime.getAnimeSeasonsByIdAsFlow(8) } returns MutableStateFlow(emptyList())
        GetMangaWithChaptersAndSeasons(anime, chapters).subscribe(8).first().first shouldBe title
        coVerify(exactly = 0) { chapters.getChapterByMangaIdAsFlow(any(), any()) }
    }

    @Test
    fun `persistent library mapping failure surfaces on the third attempt`() = runTest {
        val failure = NullPointerException("mapping")
        var attempts = 0
        every { anime.getLibraryMangaAsFlow() } returns flow {
            attempts++
            throw failure
        }
        runCatching { GetLibraryManga(anime).subscribe().first() }.exceptionOrNull() shouldBe failure
        attempts shouldBe 3
        testScheduler.currentTime shouldBe 1000L
    }

    @Test
    fun `library can recover on the final attempt`() = runTest {
        var attempts = 0
        every { anime.getLibraryMangaAsFlow() } returns flow {
            if (++attempts < 3) throw NullPointerException("mapping")
            emit(emptyList())
        }
        GetLibraryManga(anime).subscribe().first() shouldBe emptyList()
        attempts shouldBe 3
    }

    @Test
    fun `non mapping failures reach the library immediately`() = runTest {
        val failure = IllegalStateException("query")
        every { anime.getLibraryMangaAsFlow() } returns flow { throw failure }
        runCatching { GetLibraryManga(anime).subscribe().first() }.exceptionOrNull() shouldBe failure
        testScheduler.currentTime shouldBe 0L
    }
}
