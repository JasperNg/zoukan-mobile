package eu.kanade.tachiyomi.anime.ui.browse

import androidx.paging.PagingSource
import eu.kanade.domain.anime.interactor.UpdateAnime
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.category.interactor.SetMangaCategories
import tachiyomi.anime.domain.category.model.Category
import tachiyomi.anime.domain.chapter.interactor.SetMangaDefaultChapterFlags
import tachiyomi.anime.domain.manga.model.AnimeUpdate
import tachiyomi.anime.domain.season.interactor.SetAnimeDefaultSeasonFlags
import tachiyomi.anime.domain.source.interactor.DeleteSavedSearchById
import tachiyomi.anime.domain.source.interactor.GetRemoteManga
import tachiyomi.anime.domain.source.interactor.GetSavedSearchBySourceId
import tachiyomi.anime.domain.source.interactor.InsertSavedSearch
import tachiyomi.anime.domain.source.model.SavedSearch
import tachiyomi.anime.domain.source.repository.SavedSearchRepository
import tachiyomi.anime.domain.source.repository.SourcePagingSource
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference

internal class BrowseAnimeSourceScreenModelTest : AnimeScreenModelTest() {

    private val saved = MutableStateFlow<List<SavedSearch>>(emptyList())
    private val library = MutableStateFlow<List<Anime>>(emptyList())
    private val source = mockk<AnimeCatalogueSource> {
        every { id } returns SOURCE
        every { getFilterList() } answers {
            AnimeFilterList(object : AnimeFilter.CheckBox("Completed") {}, object : AnimeFilter.Text("Studio") {})
        }
    }
    private val searches = mockk<SavedSearchRepository> {
        every { getBySourceIdAsFlow(SOURCE) } returns saved
        coEvery { insert(any()) } coAnswers {
            saved.value += firstArg<SavedSearch>().copy(id = 100)
            100L
        }
        coEvery { delete(any()) } coAnswers {
            saved.value = saved.value.filterNot { it.id == firstArg<Long>() }
        }
    }
    private val update = mockk<UpdateAnime>()
    private val setCategories = mockk<SetMangaCategories>(relaxUnitFun = true)
    private val episodeFlags = mockk<SetMangaDefaultChapterFlags>(relaxUnitFun = true)
    private val seasonFlags = mockk<SetAnimeDefaultSeasonFlags>(relaxUnitFun = true)

    private fun model(searchId: Long? = null, options: List<Category> = emptyList()) = screenModel {
        BrowseAnimeSourceScreenModel(
            sourceId = SOURCE,
            savedSearchId = searchId,
            sources = mockk { every { get(SOURCE) } returns source },
            getRemote = mockk(),
            getSearches = GetSavedSearchBySourceId(searches),
            insertSearch = InsertSavedSearch(searches),
            deleteSearch = DeleteSavedSearchById(searches),
            favorites = mockk { every { subscribe(SOURCE) } returns library },
            updateAnime = update,
            categories = mockk { coEvery { await() } returns options },
            setCategories = setCategories,
            preferences = mockk { every { defaultCategory() } returns InMemoryPreference("category", -1, -1) },
            episodeFlags = episodeFlags,
            seasonFlags = seasonFlags,
        )
    }

    @Test
    fun `an unreadable filter snapshot is a page error and retry can rebuild an extension after a failure`() =
        runBlocking<Unit> {
            val remote = mockk<GetRemoteManga>()
            val params = PagingSource.LoadParams.Refresh<Long>(null, 25, false)
            val invalidListing = AnimeListing(query = "Mars", filtersJson = "[", savedSearchId = 90)
            val invalid = AnimeCataloguePagingSource(remote, source, invalidListing)
            (invalid.load(params) is PagingSource.LoadResult.Error) shouldBe true
            val paging = mockk<SourcePagingSource> {
                coEvery { load(any()) } returns PagingSource.LoadResult.Page(
                    listOf(Anime.create().copy(id = 10L, source = SOURCE) to null),
                    prevKey = null,
                    nextKey = 2L,
                )
            }
            every { remote(SOURCE, "Mars", any()) } throws NotImplementedError("Unavailable") andThen paging
            val reset = AnimeCataloguePagingSource(remote, source, AnimeListing("Mars"))
            (reset.load(params) as PagingSource.LoadResult.Error).throwable.message shouldBe "Unavailable"
            val page = reset.load(params) as PagingSource.LoadResult.Page
            page.data.single().id shouldBe 10L
            page.nextKey shouldBe 2L
        }

    @Test
    fun `saved search restores the query and a snapshot of typed extension filters and supports deletion`() {
        val model = model()
        model.state.value.listing shouldBe AnimeListing()
        val filters = source.getFilterList()
        (filters[0] as AnimeFilter.CheckBox).state = true
        (filters[1] as AnimeFilter.Text).state = "Studio A"
        model.editQuery("  snow  ")
        model.saveSearch("  Winter  ", filters)
        val savedSearch = model.state.value.savedSearches.single()
        savedSearch.source shouldBe SOURCE
        savedSearch.name shouldBe "Winter"
        savedSearch.query shouldBe "snow"
        model.saveSearch("Winter")
        coVerify(exactly = 1) { searches.insert(any()) }
        (filters[0] as AnimeFilter.CheckBox).state = false
        model.show(AnimeListing(GetRemoteManga.QUERY_LATEST))
        model.applySavedSearch(savedSearch)
        model.state.value.toolbarQuery shouldBe "snow"
        val restored = requireNotNull(model.state.value.listing).filters(source)
        restored[0].state shouldBe true
        restored[1].state shouldBe "Studio A"
        model.deleteSearch(savedSearch.id)
        model.state.value.savedSearches shouldBe emptyList<SavedSearch>()
        model.state.value.listing?.savedSearchId shouldBe null
    }

    @Test
    fun `filter sheet edits are separate from the toolbar until applied or saved`() = runBlocking<Unit> {
        val model = model()
        model.editQuery("initial")
        model.editFilters()
        val initial = withTimeout(10000) { model.state.first { it.filterDraft != null } }
        initial.filterQuery shouldBe "initial"
        model.editFilterQuery("discarded")
        model.dismissFilters()
        model.state.value.toolbarQuery shouldBe "initial"
        model.state.value.filterQuery shouldBe null

        model.editFilters()
        val filters = withTimeout(10000) {
            requireNotNull(model.state.first { it.filterDraft != null }.filterDraft)
        }
        model.editFilterQuery("  saved  ")
        model.saveSearch("My search", filters)
        saved.value.single().query shouldBe "saved"
        model.state.value.toolbarQuery shouldBe "saved"
        model.state.value.filterDraft shouldBe null
    }

    @Test
    fun `a broken saved-search subscription leaves popular and latest listings accessible`() {
        every { searches.getBySourceIdAsFlow(SOURCE) } returns flow { error("Could not load saved searches") }
        val model = model()
        model.state.value.error shouldBe "Could not load saved searches"
        model.state.value.listing shouldBe AnimeListing()
        model.clearError()
        model.show(AnimeListing(GetRemoteManga.QUERY_LATEST))
        model.state.value.error shouldBe null
        model.state.value.listing?.query shouldBe GetRemoteManga.QUERY_LATEST
    }

    @Test
    fun `opening a saved feed applies only searches for this source`() {
        val search = SavedSearch(7, SOURCE, "Test", "stars", null)
        saved.value = listOf(search)
        val model = model(search.id)
        model.state.value.listing shouldBe AnimeListing.from(search)
        model.applySavedSearch(search.copy(source = SOURCE + 1, query = "other"))
        model.state.value.toolbarQuery shouldBe "stars"
    }

    @Test
    fun `bulk favorite excludes library entries foreign sources and duplicates then applies defaults once`() {
        val anime = Anime.create().copy(source = SOURCE, id = 1)
        val other = anime.copy(id = 2)
        val existing = anime.copy(id = 3)
        library.value = listOf(existing)
        val entries = listOf(anime, anime, other, existing, anime.copy(source = SOURCE + 1, id = 4))
        val model = model()
        model.toggle(anime)
        model.selectAll(entries, invert = true)
        model.state.value.selection?.keys shouldBe setOf(2L)
        model.selectAll(entries)
        model.state.value.selection?.keys shouldBe setOf(1L, 2L)
        val writes = mutableListOf<List<AnimeUpdate>>()
        coEvery { update.awaitAll(capture(writes)) } returns true
        model.addFavorites()

        writes.single().map { it.id } shouldBe listOf(1L, 2L)
        writes.single().all { it.favorite == true && (it.dateAdded ?: 0) > 0 } shouldBe true
        coVerify(exactly = 2) { episodeFlags.await(any()) }
        coVerify(exactly = 2) { seasonFlags.await(any()) }
        coVerify(exactly = 0) { setCategories.await(any(), any()) }
        model.state.value.selection shouldBe null
    }

    @Test
    fun `category choice omits hidden categories and a failed favorite write can be retried`() {
        val visible = Category(1, "Watching", 0, 0, false)
        val model = model(options = listOf(visible, visible.copy(id = 2, hidden = true)))
        val anime = Anime.create().copy(source = SOURCE, id = 9)
        model.toggle(anime)
        model.addFavorites()
        model.state.value.categoryOptions shouldBe listOf(visible)
        coEvery { update.awaitAll(any()) } returns false
        model.commitFavorites(listOf(1))
        coVerify { setCategories.await(9, listOf(1L)) }
        model.state.value.selection?.keys shouldBe setOf(9L)
        model.state.value.adding shouldBe false
        (model.state.value.error != null) shouldBe true
    }

    private companion object {
        const val SOURCE = 45L
    }
}
