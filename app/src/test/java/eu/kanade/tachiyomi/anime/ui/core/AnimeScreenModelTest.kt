package eu.kanade.tachiyomi.anime.ui.core

import aniyomi.domain.anime.SeasonAnime
import eu.kanade.domain.anime.interactor.SetAnimeSeenStatus
import eu.kanade.domain.anime.interactor.UpdateAnime
import eu.kanade.presentation.anime.components.EpisodeSelection
import eu.kanade.presentation.anime.components.EpisodeTarget
import eu.kanade.presentation.anime.components.fillermarkAction
import eu.kanade.presentation.anime.components.formatPlaybackTime
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadManager
import eu.kanade.tachiyomi.anime.data.download.model.AnimeDownload
import eu.kanade.tachiyomi.anime.ui.detail.AnimeDetailData
import eu.kanade.tachiyomi.anime.ui.detail.AnimeDetailSource
import eu.kanade.tachiyomi.anime.ui.detail.AnimeDetails
import eu.kanade.tachiyomi.anime.ui.detail.AnimeEdits
import eu.kanade.tachiyomi.anime.ui.detail.AnimeInfoDraft
import eu.kanade.tachiyomi.anime.ui.detail.EpisodeActions
import eu.kanade.tachiyomi.anime.ui.detail.EpisodeBatchAction
import eu.kanade.tachiyomi.anime.ui.detail.EpisodeFilter
import eu.kanade.tachiyomi.anime.ui.detail.migrationEpisodeUpdates
import eu.kanade.tachiyomi.anime.ui.detail.needsDownloads
import eu.kanade.tachiyomi.anime.ui.detail.visibleEpisodes
import eu.kanade.tachiyomi.animesource.model.FetchType
import exh.source.MERGED_SOURCE_ID
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.anime.interactor.GetAnime
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.chapter.repository.ChapterRepository
import tachiyomi.anime.domain.episode.interactor.GetEpisode
import tachiyomi.anime.domain.episode.interactor.UpdateEpisode
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.episode.model.EpisodeUpdate
import tachiyomi.anime.domain.manga.interactor.SetCustomMangaInfo
import tachiyomi.anime.domain.manga.interactor.UpdateMangaNotes
import tachiyomi.anime.domain.manga.model.AnimeUpdate
import tachiyomi.anime.domain.manga.model.CustomMangaInfo
import tachiyomi.anime.domain.manga.model.MergedMangaReference
import tachiyomi.anime.domain.manga.repository.CustomMangaRepository
import tachiyomi.anime.domain.manga.repository.MangaRepository
import tachiyomi.core.common.preference.TriState
import java.io.IOException

class AnimeScreenModelTest {
    private val anime = Anime.create().copy(
        id = 42,
        ogTitle = "Original",
        ogAuthor = "Author",
        ogGenre = listOf("Drama"),
        ogStatus = 1,
        chapterFlags = Anime.EPISODE_SORTING_NUMBER or Anime.EPISODE_SORT_ASC,
    )

    @Test
    fun `include and exclude filters both need a ready index`() {
        anime.needsDownloads(false) shouldBe false
        anime.needsDownloads(true) shouldBe true
        for (filter in listOf(TriState.ENABLED_IS, TriState.ENABLED_NOT)) {
            anime.copy(chapterFlags = EpisodeFilter.Downloaded.flag(filter)).needsDownloads(false) shouldBe true
        }
    }

    @Test
    fun `batch deletion trusts completed removal without querying storage again`() = runTest {
        val downloads = mockk<AnimeDownloadManager>(relaxUnitFun = true)
        every { downloads.queueState } returns MutableStateFlow(emptyList())
        val get = mockk<GetEpisode>()
        val titles = mockk<GetAnime>()
        coEvery { get.await(any()) } answers { episode(firstArg()) }
        coEvery { titles.await(42L) } returns anime
        val actions = EpisodeActions(downloads, titles, get, mockk())
        actions.applySelection(setOf(1L, 2L), EpisodeBatchAction.Delete) shouldBe true
        coVerify(exactly = 2) { downloads.removeEpisodes(any(), anime) }
        verify(exactly = 0) { downloads.isEpisodeDownloaded(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `episode detail reuses the header flow and never subscribes to seasons`() = runTest {
        val manga = mockk<MangaRepository>()
        val chapters = mockk<ChapterRepository>()
        val rows = listOf(episode(1))
        coEvery { chapters.getChapterByMangaIdAsFlow(anime.id, false) } returns flowOf(rows)
        val source = AnimeDetailSource(
            sources = mockk(),
            getAnime = GetAnime(manga),
            mangaRepository = manga,
            chapterRepository = chapters,
            getSeasons = mockk(),
            mergedAnime = mockk(),
            mergedReferences = mockk(),
            mergedEpisodes = mockk(),
            updateAnime = mockk(),
            syncEpisodes = mockk(),
            syncSeasons = mockk(),
            preferences = mockk(),
            fetchInterval = mockk(),
            torrents = mockk(),
        )
        source.observe(anime, flowOf(anime)).first().episodes shouldBe rows
        coVerify(exactly = 0) { manga.getMangaByIdAsFlow(any()) }
        verify(exactly = 0) { manga.getAnimeSeasonsByIdAsFlow(any()) }
    }

    private fun episode(id: Long) = Episode.create().copy(id = id, mangaId = anime.id, chapterNumber = id.toDouble())

    @Test
    fun `episode order respects number and upload date with independent display and filter flags`() {
        val rows = listOf(episode(2).copy(dateUpload = 10), episode(1).copy(dateUpload = 25))
        val withFlags = anime.copy(chapterFlags = anime.chapterFlags or Anime.EPISODE_DISPLAY_NUMBER or Anime.EPISODE_SHOW_UNSEEN)
        val descending = withFlags.copy(chapterFlags = withFlags.chapterFlags and Anime.EPISODE_SORT_DIR_MASK.inv())
        val upload = withFlags.copy(
            chapterFlags = (withFlags.chapterFlags and Anime.EPISODE_SORTING_MASK.inv()) or Anime.EPISODE_SORTING_UPLOAD_DATE,
        )
        fun sorted(entry: Anime) = visibleEpisodes(entry, rows, emptySet(), false).map { it.id }
        sorted(withFlags) shouldBe listOf(1L, 2L)
        sorted(descending) shouldBe listOf(2L, 1L)
        sorted(upload) shouldBe listOf(2L, 1L)
        upload.sortDescending() shouldBe false
        upload.displayMode shouldBe Anime.EPISODE_DISPLAY_NUMBER
        upload.unreadFilter shouldBe TriState.ENABLED_IS
    }

    @Test
    fun `seen bookmark and filler filters combine and downloaded-only takes precedence`() {
        val flags = anime.chapterFlags or EpisodeFilter.Filler.flag(TriState.ENABLED_NOT) or
            EpisodeFilter.Downloaded.flag(TriState.ENABLED_NOT)
        val filtered = anime.copy(chapterFlags = flags or Anime.EPISODE_SHOW_BOOKMARKED or Anime.EPISODE_SHOW_UNSEEN)
        val rows = (1L..5L).map { id -> episode(id).copy(read = id == 1L, bookmark = id != 2L, fillermark = id == 3L) }
        visibleEpisodes(filtered, rows, setOf(4L), false).map { it.id } shouldBe listOf(5L)
        visibleEpisodes(filtered, rows, setOf(4L), true).map { it.id } shouldBe listOf(4L)
    }

    @Test
    fun `continue selects the unfinished episode regardless of sort direction`() {
        val rows = listOf(episode(1), episode(2).copy(lastPageRead = 1234), episode(3).copy(read = true))
        val descending = anime.copy(chapterFlags = Anime.EPISODE_SORTING_NUMBER or Anime.EPISODE_SORT_DESC)
        for (entry in listOf(anime, descending)) {
            val details = AnimeDetails(
                data = AnimeDetailData(entry, rows, emptyList()),
                sourceName = "Source",
                webUrl = null,
                episodes = visibleEpisodes(entry, rows, emptySet(), false),
                downloaded = emptySet(),
                queue = emptyMap(),
                downloadedOnly = false,
            )
            details.next?.id shouldBe 2L
            details.copy(episodes = listOf(rows.last())).next shouldBe null
        }
    }

    @Test
    fun `a season parent with child seasons does not look like an empty episode list`() {
        val season = mockk<SeasonAnime>()
        val data = AnimeDetailData(anime.copy(fetchType = FetchType.Seasons), emptyList(), listOf(season))
        data.isSeasons shouldBe true
        data.empty shouldBe false
        data.copy(seasons = emptyList()).empty shouldBe true
    }

    @Test
    fun `merged metadata and episode ownership are independent`() {
        val parent = anime.copy(id = 90, source = MERGED_SOURCE_ID)
        val provider = anime.copy(id = 70, source = 9)
        val ref = mockk<MergedMangaReference> {
            every { isInfoManga } returns true
            every { animeId } returns 70L
        }
        val data = AnimeDetailData(parent, listOf(episode(5)), emptyList(), mapOf(42L to anime, 70L to provider), listOf(ref))
        data.isMerged shouldBe true
        data.infoAnime shouldBe provider
        data.owner(data.episodes.single()) shouldBe anime
    }

    @Test
    fun `player milliseconds display minute and hour durations without negative timestamps`() {
        formatPlaybackTime(-1) shouldBe "0:00"
        formatPlaybackTime(90_999) shouldBe "1:30"
        formatPlaybackTime(3_661_000) shouldBe "1:01:01"
    }

    @Test
    fun `saving and resetting overrides keeps source fields live and editing notes touches only notes`() = runTest {
        val custom = mockk<CustomMangaRepository>(relaxUnitFun = true)
        val repository = mockk<MangaRepository>()
        coEvery { repository.update(any()) } returns true
        val edits = AnimeEdits(SetCustomMangaInfo(custom), UpdateMangaNotes(repository), UpdateAnime(repository, mockk()))
        val draft = AnimeInfoDraft(anime).copy(
            title = "  Alternate  ",
            author = "Author ",
            genres = "Drama, Comedy, Drama",
            description = "   ",
        )
        edits.saveInfo(anime, draft)
        edits.saveNotes(anime.id, "Look for an extra scene")
        edits.saveInfo(anime, null)
        verify { custom.set(CustomMangaInfo(id = 42, title = "Alternate", genre = listOf("Drama", "Comedy"))) }
        verify { custom.set(CustomMangaInfo(id = 42, title = null)) }
        coVerify(exactly = 2) { repository.update(match { it.id == 42L && it.coverLastModified != null }) }
        coVerify { repository.update(AnimeUpdate(id = 42, notes = "Look for an extra scene")) }
    }

    @Test
    fun `toggle reads the latest episode and relays seen status errors`() = runTest {
        val downloads = mockk<AnimeDownloadManager>()
        every { downloads.queueState } returns MutableStateFlow(emptyList())
        val get = mockk<GetEpisode>()
        val status = mockk<SetAnimeSeenStatus>()
        val unseen = episode(2)
        val seen = unseen.copy(read = true)
        coEvery { get.await(2L) } returnsMany listOf(unseen, seen, seen)
        coEvery { status.await(true, unseen) } returns SetAnimeSeenStatus.Result.Success
        coEvery { status.await(false, seen) } returnsMany listOf(
            SetAnimeSeenStatus.Result.Success,
            SetAnimeSeenStatus.Result.InternalError(IOException("write failed")),
        )
        val actions = EpisodeActions(downloads, mockk(), get, status)
        actions.toggleSeen(2)
        actions.toggleSeen(2)
        shouldThrow<IOException> { actions.toggleSeen(2) }
        coVerify(exactly = 1) { status.await(true, unseen) }
        coVerify(exactly = 2) { status.await(false, seen) }
    }

    @Test
    fun `episode selection survives grouping and drops filtered episodes`() {
        val selection = EpisodeSelection()
        val first = EpisodeTarget(1, bookmarked = false, local = true, fillermarked = false)
        val second = EpisodeTarget(2, bookmarked = false, local = false, fillermarked = true)
        selection.selectAll(listOf(first, second, first))
        selection.ids shouldBe setOf(1L, 2L)
        selection.toggleGroup(setOf(1, 2))
        selection.active shouldBe false
        selection.toggle(1)
        selection.toggleGroup(setOf(1, 2))
        selection.retain(listOf(second))
        selection.ids shouldBe setOf(2L)
        selection.toggle(2)
        selection.active shouldBe false
    }

    @Test
    fun `batch seen changes use one tracker update and skip vanished episodes`() = runTest {
        val downloads = mockk<AnimeDownloadManager>()
        every { downloads.queueState } returns MutableStateFlow(emptyList())
        val get = mockk<GetEpisode>()
        val status = mockk<SetAnimeSeenStatus>()
        val first = episode(1)
        val second = episode(2)
        coEvery { get.await(1L) } returns first
        coEvery { get.await(2L) } returns second
        coEvery { get.await(3L) } returns null
        coEvery { status.await(true, first, second) } returns SetAnimeSeenStatus.Result.Success
        val actions = EpisodeActions(downloads, mockk(), get, status, mockk())
        actions.applySelection(setOf(1L, 2L, 3L), EpisodeBatchAction.Seen) shouldBe true
        coVerify(exactly = 1) { status.await(true, first, second) }
    }

    @Test
    fun `batch fillermark marks mixed selections and clears only fully marked selections`() {
        val unmarked = EpisodeTarget(1, bookmarked = true, local = true, fillermarked = false)
        val marked = EpisodeTarget(2, bookmarked = false, local = false, fillermarked = true)
        listOf(unmarked).fillermarkAction() shouldBe EpisodeBatchAction.Fillermark
        listOf(marked, unmarked).fillermarkAction() shouldBe EpisodeBatchAction.Fillermark
        listOf(marked, unmarked.copy(fillermarked = true)).fillermarkAction() shouldBe EpisodeBatchAction.Unfillermark
    }

    @Test
    fun `batch fillermark updates all selected episodes`() = runTest {
        val downloads = mockk<AnimeDownloadManager>()
        every { downloads.queueState } returns MutableStateFlow(emptyList())
        val update = mockk<UpdateEpisode>(relaxUnitFun = true)
        val actions = EpisodeActions(downloads, mockk(), mockk(), mockk(), update)
        actions.applySelection(setOf(1L, 2L), EpisodeBatchAction.Fillermark) shouldBe true
        actions.applySelection(setOf(1L, 2L), EpisodeBatchAction.Unfillermark) shouldBe true
        coVerify(exactly = 1) {
            update.awaitAll(listOf(EpisodeUpdate(id = 1L, fillermark = true), EpisodeUpdate(id = 2L, fillermark = true)))
        }
        coVerify(exactly = 1) {
            update.awaitAll(listOf(EpisodeUpdate(id = 1L, fillermark = false), EpisodeUpdate(id = 2L, fillermark = false)))
        }
    }

    @Test
    fun `downloads target the owning anime of a merged episode`() = runTest {
        val downloads = mockk<AnimeDownloadManager>()
        every { downloads.queueState } returns MutableStateFlow(emptyList())
        val get = mockk<GetEpisode>()
        val titles = mockk<GetAnime>()
        val episode = episode(4)
        every { downloads.getQueuedDownloadOrNull(4L) } returns null
        coEvery { get.await(4L) } returns episode
        coEvery { titles.await(42L) } returns anime
        coEvery { downloads.enqueue(anime, listOf(episode)) } returns true
        val actions = EpisodeActions(downloads, titles, get, mockk(), mockk())
        actions.download(4, ChapterDownloadAction.START) shouldBe true
        coVerify(exactly = 1) { downloads.enqueue(anime, listOf(episode)) }
    }

    @Test
    fun `retry restarts the failed item instead of enqueueing a duplicate`() = runTest {
        val downloads = mockk<AnimeDownloadManager>(relaxUnitFun = true)
        val failed = mockk<AnimeDownload> { every { status } returns AnimeDownload.State.ERROR }
        every { downloads.queueState } returns MutableStateFlow(listOf(failed))
        every { downloads.getQueuedDownloadOrNull(4L) } returns failed
        every { downloads.startDownloadNow(4L) } returns mockk()
        val actions = EpisodeActions(downloads, mockk(), mockk(), mockk(), mockk())
        actions.download(4, ChapterDownloadAction.START) shouldBe true
        verify(exactly = 1) { downloads.startDownloadNow(4L) }
        coVerify(exactly = 0) { downloads.enqueue(any(), any()) }
    }

    @Test
    fun `migration preserves stronger destination progress and matches unnumbered specials by name`() {
        val old = listOf(
            episode(1).copy(read = true, bookmark = true),
            episode(2).copy(lastPageRead = 50),
            episode(3).copy(lastPageRead = 800, totalPages = 1000),
            episode(4).copy(chapterNumber = -1.0, name = "Extra", fillermark = true),
        )
        val target = listOf(
            episode(1).copy(id = 11),
            episode(2).copy(id = 12, lastPageRead = 75),
            episode(3).copy(id = 13),
            episode(4).copy(id = 14, chapterNumber = -1.0, name = "extra"),
            episode(5).copy(id = 15, chapterNumber = -1.0, name = "Outtakes"),
        )
        migrationEpisodeUpdates(old, target) shouldBe listOf(
            EpisodeUpdate(id = 11, read = true, bookmark = true, lastPageRead = 0),
            EpisodeUpdate(id = 13, lastPageRead = 800, totalPages = 1000),
            EpisodeUpdate(id = 14, fillermark = true),
        )
    }
}
