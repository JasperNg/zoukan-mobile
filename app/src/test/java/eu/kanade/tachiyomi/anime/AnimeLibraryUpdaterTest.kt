package eu.kanade.tachiyomi.anime

import eu.kanade.domain.anime.interactor.SyncEpisodesWithSource
import eu.kanade.tachiyomi.anime.data.library.AnimeLibraryUpdatePolicy
import eu.kanade.tachiyomi.anime.data.library.AnimeLibraryUpdater
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.SAnime
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.library.model.LibraryManga
import tachiyomi.anime.domain.library.service.LibraryPreferences
import tachiyomi.anime.domain.libraryUpdateError.repository.LibraryUpdateErrorRepository
import tachiyomi.anime.domain.libraryUpdateErrorMessage.repository.LibraryUpdateErrorMessageRepository
import tachiyomi.anime.domain.manga.interactor.FetchInterval
import tachiyomi.anime.domain.manga.repository.MangaRepository
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import java.io.IOException

class AnimeLibraryUpdaterTest {
    @Test
    fun `excluded category wins unless a category is targeted and smart update rules respect progress and time`() {
        val policy = AnimeLibraryUpdatePolicy(
            setOf("1"),
            setOf("2"),
            setOf(
                LibraryPreferences.ANIME_HAS_UNSEEN,
                LibraryPreferences.ANIME_NON_COMPLETED,
                LibraryPreferences.ANIME_OUTSIDE_RELEASE_PERIOD,
            ),
            100L,
        )
        val entry = libraryEntry(1, 1)
        policy.include(entry, -1) shouldBe true
        policy.include(entry.copy(categories = listOf(1, 2)), -1) shouldBe false
        policy.include(entry.copy(categories = listOf(1, 2)), 2) shouldBe true
        policy.include(entry.copy(readCount = 0), -1) shouldBe false
        policy.include(entry.copy(manga = entry.manga.copy(nextUpdate = 101)), -1) shouldBe false
        policy.include(entry.copy(manga = entry.manga.copy(ogStatus = SAnime.COMPLETED.toLong())), -1) shouldBe false
    }

    @Test
    fun `only the configured number of sources run and a failed title does not stop its neighbors`() = runTest {
        val entries = (1L..9L).map { libraryEntry(it, (it % 3) + 1) }
        val titles = mockk<MangaRepository> {
            coEvery { getLibraryManga() } returns entries
            coEvery { getMangaById(any()) } returns mockk { every { favorite } returns true }
        }
        val prefs = mockk<LibraryPreferences> {
            every { updateCategories() } returns pref(emptySet())
            every { updateCategoriesExclude() } returns pref(emptySet())
            every { autoUpdateMangaRestrictions() } returns pref(emptySet())
            every { autoUpdateMetadata() } returns pref(false)
            every { lastUpdatedTimestamp() } returns pref(0L)
        }
        val active = mutableSetOf<Long>()
        var highWater = 0
        val fetched = mutableListOf<String>()
        val sources = (1L..3L).associateWith { sourceId ->
            mockk<AnimeSource> {
                every { id } returns sourceId
                coEvery { getEpisodeList(any()) } coAnswers {
                    val title = firstArg<SAnime>().url
                    check(active.add(sourceId))
                    highWater = maxOf(highWater, active.size)
                    delay(5)
                    active.remove(sourceId)
                    fetched += title
                    if (title == "/4") throw IOException("offline")
                    emptyList()
                }
            }
        }
        val manager = mockk<AnimeSourceManager> {
            every { isInitialized } returns MutableStateFlow(true)
            every { getOrStub(any()) } answers { sources.getValue(firstArg()) }
        }
        val episodes = mockk<SyncEpisodesWithSource> {
            coEvery { await(any(), any(), any(), any(), any()) } returns emptyList()
        }
        val errors = mockk<LibraryUpdateErrorRepository>(relaxUnitFun = true)
        val messages = mockk<LibraryUpdateErrorMessageRepository> {
            coEvery { insert(any()) } returns 51L
        }
        val updater = AnimeLibraryUpdater(
            prefs, manager, titles, mockk(), FetchInterval(mockk()), mockk(), episodes, mockk(), mockk(), errors, messages, mockk(relaxUnitFun = true),
        ) { error("No downloads requested") }
        val report = updater.update(2)
        report.failures shouldBe 1
        highWater shouldBe 2
        fetched.sorted() shouldBe entries.map { it.manga.url }
        coVerify { errors.upsert(match { it.mangaId == 4L && it.messageId == 51L }) }
        coVerify(exactly = 8) { episodes.await(any(), any(), any(), any(), any()) }
    }

    private fun <T> pref(value: T) = InMemoryPreference("test", null, value)

    private fun libraryEntry(id: Long, source: Long) = LibraryManga(
        manga = Anime.create().copy(id = id, source = source, url = "/$id", ogTitle = "Title $id"),
        categories = listOf(1L),
        totalChapters = 2,
        readCount = 2,
        bookmarkCount = 0,
        bookmarkReadCount = 0,
        chapterFlags = 0,
        fillermarkCount = 0,
        latestUpload = 0,
        chapterFetchedAt = 0,
        lastRead = 0,
    )
}
