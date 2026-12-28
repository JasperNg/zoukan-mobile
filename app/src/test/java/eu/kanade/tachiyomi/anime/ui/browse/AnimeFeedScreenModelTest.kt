package eu.kanade.tachiyomi.anime.ui.browse

import androidx.paging.PagingSource
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.source.interactor.DeleteFeedSavedSearchById
import tachiyomi.anime.domain.source.interactor.GetFeedSavedSearchGlobal
import tachiyomi.anime.domain.source.interactor.GetRemoteManga
import tachiyomi.anime.domain.source.interactor.GetSavedSearchGlobalFeed
import tachiyomi.anime.domain.source.interactor.InsertFeedSavedSearch
import tachiyomi.anime.domain.source.interactor.ReorderFeed
import tachiyomi.anime.domain.source.model.FeedSavedSearch
import tachiyomi.anime.domain.source.model.FeedSavedSearchUpdate
import tachiyomi.anime.domain.source.model.SavedSearch
import tachiyomi.anime.domain.source.repository.FeedSavedSearchRepository
import tachiyomi.anime.domain.source.repository.SourcePagingSource
import tachiyomi.anime.domain.source.repository.SourceRepository

internal class AnimeFeedScreenModelTest : AnimeScreenModelTest() {
    @Test
    fun `retry reconnects the feed after a failed subscription`() {
        val repository = mockk<FeedSavedSearchRepository> {
            every { getGlobalAsFlow() } returns flow<List<FeedSavedSearch>> { error("Unavailable") } andThen
                flowOf(emptyList())
        }
        val model = screenModel {
            AnimeFeedScreenModel(
                sources = object : AnimeSourceManager by mockk<AnimeSourceManager>() {
                    override val catalogueSources = flowOf(emptyList<AnimeCatalogueSource>())
                },
                getFeed = GetFeedSavedSearchGlobal(repository),
                getFeedSearches = GetSavedSearchGlobalFeed(repository),
                getSearches = mockk(),
                insertFeed = InsertFeedSavedSearch(repository),
                deleteFeed = DeleteFeedSavedSearchById(repository),
                reorderFeed = ReorderFeed(repository),
                remote = mockk(),
            )
        }
        model.start()
        model.state.value.loadError shouldBe "Unavailable"
        model.refresh()
        model.state.value.loadError shouldBe null
        model.state.value.rows shouldBe emptyList<AnimeFeedScreenModel.Row>()
        coVerify(exactly = 0) { repository.getGlobalFeedSavedSearch() }
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `latest and saved search feeds reuse results after reorder and can be removed separately`(
        latestFirst: Boolean,
    ) = runBlocking {
        val rows = MutableStateFlow<List<FeedSavedSearch>>(emptyList())
        val source = mockk<AnimeCatalogueSource> {
            every { id } returns 42L
            every { name } returns "Source"
            every { supportsLatest } returns true
            every { getFilterList() } returns AnimeFilterList()
        }
        val search = SavedSearch(7, source.id, "Science", "space", null)
        val repository = mockk<FeedSavedSearchRepository> {
            every { getGlobalAsFlow() } returns rows
            coEvery { getGlobal() } coAnswers { rows.value }
            coEvery { getGlobalFeedSavedSearch() } returns listOf(search)
            coEvery { insert(any()) } coAnswers {
                val id = rows.value.size + 1L
                rows.value += firstArg<FeedSavedSearch>().copy(id = id, feedOrder = id)
                id
            }
            coEvery { delete(any()) } coAnswers {
                val id = firstArg<Long>()
                rows.value = rows.value.filterNot { it.id == id }
            }
            coEvery { updatePartial(any<List<FeedSavedSearchUpdate>>()) } coAnswers {
                val old = rows.value.associateBy { it.id }
                rows.value = firstArg<List<FeedSavedSearchUpdate>>().map {
                    old.getValue(it.id).copy(feedOrder = requireNotNull(it.feedOrder))
                }
            }
        }
        val releaseSecond = CompletableDeferred<Unit>()
        fun paging(isFirst: Boolean) = mockk<SourcePagingSource> {
            coEvery { load(any()) } coAnswers {
                if (!isFirst) releaseSecond.await()
                PagingSource.LoadResult.Page(
                    data = listOf(Anime.create().copy(id = 8, source = source.id) to null),
                    prevKey = null,
                    nextKey = null,
                )
            }
        }
        val latest = paging(latestFirst)
        val saved = paging(!latestFirst)
        val catalog = mockk<SourceRepository> {
            every { getLatest(42) } returns latest
            every { search(42, "space", any()) } returns saved
        }
        val model = screenModel {
            AnimeFeedScreenModel(
                sources = object : AnimeSourceManager by mockk<AnimeSourceManager>() {
                    override val catalogueSources = flowOf(listOf(source))
                    override fun getVisibleCatalogueSources() = listOf(source)
                },
                getFeed = GetFeedSavedSearchGlobal(repository),
                getFeedSearches = GetSavedSearchGlobalFeed(repository),
                getSearches = mockk { coEvery { await(42) } returns listOf(search) },
                insertFeed = InsertFeedSavedSearch(repository),
                deleteFeed = DeleteFeedSavedSearchById(repository),
                reorderFeed = ReorderFeed(repository),
                remote = GetRemoteManga(catalog),
            )
        }

        model.start()
        model.chooseSource()
        model.state.value.available shouldBe listOf(source)
        model.chooseSearch(source)
        model.state.value.searches shouldBe listOf(search)
        suspend fun awaitResults(expected: Int) = withTimeout(10000) {
            model.state.first { state ->
                check(state.loadError == null) { state.loadError.orEmpty() }
                check(!state.failed) { "Failed to update feed" }
                state.rows.orEmpty().forEach { row ->
                    check(row.preview.error == null) { row.preview.error.orEmpty() }
                }
                state.rows?.count { it.preview.entries?.singleOrNull()?.id == 8L } == expected
            }
        }
        model.createFeed(source, null)
        if (latestFirst) awaitResults(1)
        model.createFeed(source, search)
        val first = awaitResults(1).rows.orEmpty().single { it.preview.entries != null }
        first.feed.savedSearch shouldBe if (latestFirst) null else search.id
        model.createFeed(source, search)
        model.createFeed(source, search.copy(source = 43))
        coVerify(exactly = 2) { repository.insert(any()) }
        model.changeOrder(rows.value.last(), 0)
        rows.value.map { it.savedSearch } shouldBe listOf(7L, null)
        model.state.value.rows?.map { it.title } shouldBe listOf("Science", "Source")
        releaseSecond.complete(Unit)
        awaitResults(2)
        model.removeFeed(rows.value.first())
        model.state.value.rows?.single()?.feed?.savedSearch shouldBe null
        coVerify(exactly = 1) { latest.load(any()) }
        coVerify(exactly = 1) { saved.load(any()) }
        verify(exactly = 1) { catalog.search(42, "space", any()) }
        verify(exactly = 1) { catalog.getLatest(42) }
    }
}
