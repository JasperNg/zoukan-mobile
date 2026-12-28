package eu.kanade.tachiyomi.anime

import eu.kanade.domain.anime.interactor.SyncEpisodesWithSource
import eu.kanade.domain.anime.interactor.SyncSeasonsWithSource
import eu.kanade.domain.anime.interactor.UpdateAnime
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.anime.data.AnimeDatabase
import tachiyomi.anime.data.AnimeDatabaseHandler
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.anime.model.NoSeasonsException
import tachiyomi.anime.domain.chapter.interactor.ShouldUpdateDbChapter
import tachiyomi.anime.domain.chapter.repository.ChapterRepository
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.episode.model.NoEpisodesException
import tachiyomi.anime.domain.library.service.LibraryPreferences
import tachiyomi.anime.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.anime.domain.manga.repository.MangaRepository
import tachiyomi.anime.domain.season.interactor.ShouldUpdateDbSeason
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference

class SyncEpisodesWithSourceTest {
    private val anime = Anime.create().copy(id = 8, source = 9, url = "/show", ogTitle = "Example")
    private val source = mockk<AnimeSource> { every { id } returns 9L }
    private val database = mockk<AnimeDatabase> {
        every { excluded_scanlatorsQueries.getExcludedScanlatorsByAnimeId(8).executeAsList() } returns listOf("Hidden")
    }
    private val handler = mockk<AnimeDatabaseHandler> {
        coEvery { await<Any>(true, any()) } coAnswers {
            val transaction = secondArg<suspend AnimeDatabase.() -> Any>()
            transaction(database)
        }
    }
    private val repository = mockk<ChapterRepository>(relaxUnitFun = true)
    private val preferences = mockk<LibraryPreferences> {
        every { markDuplicateReadChapterAsRead() } returns InMemoryPreference("duplicate", null, setOf("new"))
    }
    private val update = mockk<UpdateAnime>(relaxUnitFun = true)
    private val renamed = mutableListOf<Long>()
    private val sync = SyncEpisodesWithSource(handler, repository, ShouldUpdateDbChapter(), update, preferences) { _, _, old, _ ->
        renamed += old.id
    }

    @Test
    fun `sync recognizes numbers, deduplicates URLs and suppresses excluded and previously seen releases`() = runTest {
        val old = Episode.create().copy(id = 4, mangaId = 8, url = "/old", name = "First", chapterNumber = 1.0, read = true)
        coEvery { repository.getChapterByMangaId(8) } returns listOf(old)
        var inserted = emptyList<Episode>()
        coEvery { repository.addAll(any()) } answers {
            firstArg<List<Episode>>().mapIndexed { index, item -> item.copy(id = 10L + index) }.also { inserted = it }
        }
        val raw = listOf(
            item("/three", "Example - Episode 3").apply { date_upload = 98765L },
            item("/three", "Duplicate"),
            item("/two", "Episode 2").apply { scanlator = " Hidden " },
            item("/first-again", "Episode 1"),
            item("/old", "Episode 1"),
        )
        val additions = sync.await(raw, anime, source)
        additions.map { it.id } shouldBe listOf(10L)
        additions.single().name shouldBe "Episode 3"
        inserted.map { it.sourceOrder } shouldBe listOf(0L, 1L, 2L)
        inserted.map { it.episodeNumber } shouldBe listOf(3.0, 2.0, 1.0)
        inserted.map { it.dateUpload } shouldBe listOf(98765L, 98765L, 98765L)
        inserted.zipWithNext().all { (newer, older) -> newer.dateFetch > older.dateFetch } shouldBe true
        inserted.last().seen shouldBe true
        renamed shouldBe listOf(4L)
        coVerify(exactly = 0) { repository.removeChaptersWithIds(any()) }
        coVerify { update.recordFetch(anime, any(), 0L to 0L, false, true) }
    }

    @Test
    fun `URL replacement retains playback progress, row identity, bookmarks and filler state`() {
        val old = Episode.create().copy(
            id = 42, mangaId = 8, url = "/old", name = "Episode 3", chapterNumber = 3.0,
            lastPageRead = 91, totalPages = 1280, dateFetch = 123, bookmark = true, fillermark = true,
        )
        val item = Episode.create().copy(mangaId = 8, url = "/new", name = "Third", chapterNumber = 3.0)
        val changes = sync.reconcile(listOf(item), listOf(old), 9999, false)
        changes.new shouldBe emptyList()
        changes.removed shouldBe emptyList()
        changes.updated.single().second shouldBe old.copy(url = "/new", name = "Third")
    }

    @Test
    fun `a new dub preceding a URL replacement cannot take the original release playback history`() {
        val old = Episode.create().copy(
            id = 19,
            mangaId = 8,
            url = "/old",
            name = "Episode 1",
            scanlator = "Sub",
            chapterNumber = 1.0,
            lastPageRead = 96,
            bookmark = true,
        )
        val sub = old.copy(id = -1, url = "/sub", lastPageRead = 0, bookmark = false)
        val dub = sub.copy(url = "/dub", scanlator = "Dub")
        val changes = sync.reconcile(listOf(dub, sub), listOf(old), 1000, false)
        changes.removed shouldBe emptyList()
        changes.new.single().url shouldBe "/dub"
        changes.new.single().bookmark shouldBe false
        changes.updated.single().second shouldBe old.copy(url = "/sub", sourceOrder = 1)
    }

    @Test
    fun `failed inserts cannot remove existing rows or rename downloads`() = runTest {
        coEvery { repository.getChapterByMangaId(8) } returns listOf(Episode.create().copy(id = 42, url = "/old"))
        coEvery { repository.addAll(any()) } returns emptyList()
        shouldThrow<IllegalStateException> { sync.await(listOf(item("/1", "Episode 1")), anime, source) }
        coVerify(exactly = 0) { repository.removeChaptersWithIds(any()) }
        renamed shouldBe emptyList()
    }

    @Test
    fun `an empty remote list never clears the anime`() = runTest {
        shouldThrow<NoEpisodesException> { sync.await(emptyList(), anime, source) }
        coVerify(exactly = 0) { handler.await<Any>(any(), any()) }
    }

    @Test
    fun `season sync links unique children in order and detaches removed seasons without deleting them`() = runTest {
        val titles = mockk<MangaRepository>(relaxUnitFun = true)
        coEvery { titles.getChildrenByParentId(8) } returns listOf(anime.copy(id = 100, url = "/removed"))
        coEvery { titles.insertNetworkManga(any(), true) } answers {
            firstArg<List<Anime>>().mapIndexed { index, child -> child.copy(id = index + 1L) }
        }
        coEvery { update.awaitAll(any()) } returns true
        val syncSeasons = SyncSeasonsWithSource(handler, update, titles, NetworkToLocalManga(titles), ShouldUpdateDbSeason())
        val season = SAnime.create().apply {
            url = "/s2"
            title = "Example Season 2"
        }
        val children = syncSeasons.await(listOf(season, season), anime, source)
        children.single().seasonNumber shouldBe 2.0
        children.single().parentId shouldBe 8L
        children.single().seasonSourceOrder shouldBe 0L
        coVerify { titles.removeParentIdByIds(listOf(100L)) }
        coVerify(exactly = 0) { titles.deleteManga(any()) }
        shouldThrow<NoSeasonsException> { syncSeasons.await(emptyList(), anime, source) }
    }

    private fun item(path: String, title: String) = SEpisode.create().apply {
        url = path
        name = title
    }
}
