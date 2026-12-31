package eu.kanade.tachiyomi.anime.ui.core

import androidx.compose.ui.unit.dp
import eu.kanade.domain.anime.interactor.AnimeDownloadOwner
import eu.kanade.domain.anime.interactor.GetAnimeDownloadOwners
import eu.kanade.presentation.anime.library.animeGridColumns
import eu.kanade.tachiyomi.anime.ui.library.AnimeLibraryFilter
import eu.kanade.tachiyomi.anime.ui.library.AnimeLibraryItem
import eu.kanade.tachiyomi.anime.ui.library.AnimeLibraryOptions
import eu.kanade.tachiyomi.anime.ui.library.AnimeLibraryScreenModel
import eu.kanade.tachiyomi.anime.ui.library.editedCategories
import eu.kanade.tachiyomi.anime.ui.library.libraryOwners
import eu.kanade.tachiyomi.anime.ui.library.libraryPages
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.animesource.model.SAnime
import exh.source.MERGED_SOURCE_ID
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.category.model.Category
import tachiyomi.anime.domain.library.model.LibraryManga
import tachiyomi.anime.domain.library.model.LibrarySort
import tachiyomi.core.common.preference.TriState
import tachiyomi.source.local.entries.anime.LocalAnimeSource

class AnimeLibraryScreenModelTest {
    @Test
    fun `dense grids respect viewport padding and spacing without increasing the requested count`() {
        animeGridColumns(10, 0.dp) shouldBe 1
        animeGridColumns(10, 335.dp) shouldBe 2
        animeGridColumns(10, 336.dp) shouldBe 3
        animeGridColumns(10, 360.dp) shouldBe 3
        animeGridColumns(10, 1200.dp) shouldBe 10
        animeGridColumns(2, 1200.dp) shouldBe 2
    }

    @Test
    fun `all merged and season parents use one batch each and retain shared children`() = runTest {
        val merged = listOf(1L, 2L).map { item(it, "Merge", source = MERGED_SOURCE_ID).entry }
        val seasons = listOf(3L, 4L).map {
            val row = item(it, "Season").entry
            row.copy(manga = row.manga.copy(fetchType = FetchType.Seasons))
        }
        val shared = listOf(AnimeDownloadOwner(100, 20, "Shared"))
        val owners = mockk<GetAnimeDownloadOwners> {
            coEvery { awaitForMergedParents(setOf(1L, 2L)) } returns mapOf(1L to shared, 2L to shared)
            coEvery { awaitForSeasonParents(setOf(3L, 4L)) } returns mapOf(3L to shared, 4L to shared)
        }
        val result = owners.libraryOwners(merged + seasons + merged + item(5, "Single").entry)
        result shouldBe (1L..4L).associateWith { shared }
        coVerify(exactly = 1) { owners.awaitForMergedParents(any()) }
        coVerify(exactly = 1) { owners.awaitForSeasonParents(any()) }
    }

    private val system = Category(0, "", 0, 0, hidden = false)
    private val regular = Category(1, "Watch list", 1, 0, hidden = false)
    private val hidden = Category(2, "Archive", 2, 0, hidden = true)
    private val categories = listOf(hidden, system, regular)
    private val ascending = LibrarySort(LibrarySort.Type.Alphabetical, LibrarySort.Direction.Ascending)

    @Test
    fun `tracks are requested only for visible tracker sorting or an active filter`() {
        val mean = ascending.copy(type = LibrarySort.Type.TrackerMean)
        val settings = AnimeLibraryOptions(sort = ascending, perCategory = true)
        val pages = listOf(regular, hidden.copy(flags = mean.flag))
        settings.requiresTracks(pages) shouldBe false
        settings.copy(showHidden = true).requiresTracks(pages) shouldBe true
        settings.copy(perCategory = false, sort = mean).requiresTracks(pages) shouldBe true
        settings.copy(filters = mapOf(AnimeLibraryFilter.Tracked to TriState.ENABLED_NOT)).requiresTracks(pages) shouldBe true
    }

    private fun item(
        id: Long,
        title: String,
        memberships: List<Long> = listOf(1L),
        seen: Long = 0,
        source: Long = 15,
    ) = AnimeLibraryItem(
        entry = LibraryManga(
            manga = Anime.create().copy(
                id = id,
                source = source,
                ogTitle = title,
                ogAuthor = "Sora",
                ogGenre = listOf("Adventure", "Slice of life"),
                ogStatus = SAnime.COMPLETED.toLong(),
            ),
            categories = memberships,
            totalChapters = 12,
            readCount = seen,
            bookmarkCount = if (seen > 0) 1 else 0,
            bookmarkReadCount = 0,
            fillermarkCount = 0,
            chapterFlags = 0,
            latestUpload = 0,
            chapterFetchedAt = 0,
            lastRead = 0,
        ),
        sourceName = "Source 15",
        language = "en",
    )

    @Test
    fun `hidden-only entries never fall back to uncategorized and shared entries are selected once`() {
        val rows = listOf(
            item(1, "Hidden", listOf(2)),
            item(2, "Both", listOf(2, 1, 1)),
            item(3, "Default", emptyList()),
        )
        val options = AnimeLibraryOptions(sort = ascending)
        val normal = libraryPages(categories, rows, options, "")
        normal.map { it.category.id } shouldBe listOf(0L, 1L)
        normal.flatMap { it.items }.map { it.id } shouldBe listOf(3L, 2L)
        val all = libraryPages(categories, rows, options.copy(showHidden = true), "")
        all.last().items.map { it.id } shouldBe listOf(2L, 1L)
        val state = AnimeLibraryScreenModel.State(pages = all, categories = categories, selection = setOf(2L))
        state.selected.map { it.id } shouldBe listOf(2L)
        state.selectableCategories shouldBe listOf(regular)
        state.copy(options = options.copy(showHidden = true)).selectableCategories shouldBe listOf(regular, hidden)
        editedCategories(listOf(1L, 2L), mapOf(1L to false, 3L to true)) shouldBe listOf(2L, 3L)
    }

    @Test
    fun `tri-state filters combine downloaded unseen started bookmarked completed and tracked`() {
        val rows = listOf(
            item(1, "Fresh").copy(downloads = 1, tracked = true),
            item(2, "Watching", seen = 2).copy(downloads = 1, tracked = true),
            item(3, "Done", seen = 12).copy(downloads = 1, tracked = true),
            item(4, "Other", seen = 3).copy(downloads = 1),
            item(5, "Stream", seen = 3).copy(tracked = true),
        )
        val filters = AnimeLibraryFilter.entries.filterNot { it == AnimeLibraryFilter.CustomInterval }
            .associateWith { TriState.ENABLED_IS }
        fun filtered(values: Map<AnimeLibraryFilter, TriState>) =
            libraryPages(categories, rows, AnimeLibraryOptions(filters = values), "").flatMap { it.items }.map { it.id }
        filtered(filters) shouldBe listOf(2L)
        filtered(filters + (AnimeLibraryFilter.Tracked to TriState.ENABLED_NOT)) shouldBe listOf(4L)
        filtered(filters + (AnimeLibraryFilter.Unseen to TriState.ENABLED_NOT)) shouldBe listOf(3L)
        filtered(filters + (AnimeLibraryFilter.Downloaded to TriState.ENABLED_NOT)) shouldBe listOf(5L)
    }

    @Test
    fun `downloaded-only allows local anime and search matches original metadata and negative genre tokens`() {
        val rows = listOf(item(1, "Forest"), item(2, "Local", source = LocalAnimeSource.ID))
        val options = AnimeLibraryOptions(downloadedOnly = true)
        libraryPages(categories, rows, options, "adventure, -horror").single().items.map { it.id } shouldBe listOf(2L)
        libraryPages(categories, rows, options, "-slice").isEmpty() shouldBe true
        rows.first().matches("FoReSt") shouldBe true
        rows.first().matches("sora") shouldBe true
        rows.first().matches("source 15") shouldBe true
    }

    @Test
    fun `a library with only hidden entries can reveal them from the empty state`() {
        val rows = listOf(item(1, "Hidden", listOf(2)))
        val categories = listOf(system, hidden)
        libraryPages(categories, rows, AnimeLibraryOptions(), "") shouldBe emptyList()
        libraryPages(categories, rows, AnimeLibraryOptions(showHidden = true), "").single().items shouldBe rows
    }

    @Test
    fun `downloaded-only temporarily supersedes a saved exclude-downloaded filter`() {
        val options = AnimeLibraryOptions(
            filters = mapOf(AnimeLibraryFilter.Downloaded to TriState.ENABLED_NOT),
            downloadedOnly = true,
        )
        val rows = listOf(item(1, "Offline").copy(downloads = 2), item(2, "Online"))
        libraryPages(categories, rows, options, "").single().items.single().id shouldBe 1L
        libraryPages(categories, rows, options.copy(downloadedOnly = false), "").single().items.single().id shouldBe 2L
    }

    @Test
    fun `sorting keeps finished entries last and respects category-specific flags`() {
        val rows = listOf(item(1, "Zinc", seen = 8), item(2, "Blue", seen = 10), item(3, "Aqua", seen = 12))
        val count = LibrarySort(LibrarySort.Type.UnreadCount, LibrarySort.Direction.Ascending)
        val page = regular.copy(flags = count.flag)
        fun ordered(options: AnimeLibraryOptions) =
            libraryPages(listOf(page), rows, options, "").single().items.map { it.id }
        val options = AnimeLibraryOptions(sort = ascending)
        ordered(options) shouldBe listOf(3L, 2L, 1L)
        ordered(options.copy(perCategory = true)) shouldBe listOf(2L, 1L, 3L)
        ordered(options.copy(sort = count.copy(direction = LibrarySort.Direction.Descending))) shouldBe listOf(1L, 2L, 3L)
    }

    @Test
    fun `no search results suppress empty category tabs only when requested`() {
        val rows = listOf(item(1, "Cloud"))
        libraryPages(categories, rows, AnimeLibraryOptions(), "No match") shouldBe emptyList()
        val pages = libraryPages(categories, rows, AnimeLibraryOptions(showEmpty = true), "No match")
        pages.single().category shouldBe regular
        pages.single().items shouldBe emptyList()
    }
}
