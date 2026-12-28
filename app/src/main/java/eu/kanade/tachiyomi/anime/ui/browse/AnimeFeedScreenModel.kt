package eu.kanade.tachiyomi.anime.ui.browse

import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import tachiyomi.anime.domain.source.interactor.DeleteFeedSavedSearchById
import tachiyomi.anime.domain.source.interactor.GetFeedSavedSearchGlobal
import tachiyomi.anime.domain.source.interactor.GetRemoteManga
import tachiyomi.anime.domain.source.interactor.GetSavedSearchBySourceId
import tachiyomi.anime.domain.source.interactor.GetSavedSearchGlobalFeed
import tachiyomi.anime.domain.source.interactor.InsertFeedSavedSearch
import tachiyomi.anime.domain.source.interactor.ReorderFeed
import tachiyomi.anime.domain.source.model.FeedSavedSearch
import tachiyomi.anime.domain.source.model.SavedSearch
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class AnimeFeedScreenModel(
    private val sources: AnimeSourceManager = Injekt.get(),
    private val getFeed: GetFeedSavedSearchGlobal = Injekt.get(),
    private val getFeedSearches: GetSavedSearchGlobalFeed = Injekt.get(),
    private val getSearches: GetSavedSearchBySourceId = Injekt.get(),
    private val insertFeed: InsertFeedSavedSearch = Injekt.get(),
    private val deleteFeed: DeleteFeedSavedSearchById = Injekt.get(),
    private val reorderFeed: ReorderFeed = Injekt.get(),
    private val remote: GetRemoteManga = Injekt.get(),
) : StateScreenModel<AnimeFeedScreenModel.State>(State()) {

    data class Row(
        val feed: FeedSavedSearch,
        val source: AnimeCatalogueSource?,
        val search: SavedSearch?,
        val preview: AnimePreview = AnimePreview(),
    ) {
        val title = search?.name ?: source?.name ?: feed.source.toString()
        val listing = when {
            search != null -> AnimeListing.from(search)
            source?.supportsLatest == true -> AnimeListing(GetRemoteManga.QUERY_LATEST)
            else -> AnimeListing()
        }
    }

    data class State(
        val rows: List<Row>? = null,
        val available: List<AnimeCatalogueSource>? = null,
        val selected: AnimeCatalogueSource? = null,
        val searches: List<SavedSearch>? = null,
        val failed: Boolean = false,
        val loadError: String? = null,
    ) {
        fun contains(source: Long, search: Long?) =
            rows.orEmpty().any { it.feed.source == source && it.feed.savedSearch == search }
    }

    private val requests = mutableMapOf<Long, Job>()
    private val permits = Semaphore(6)
    private var observation: Job? = null

    fun start() {
        if (observation?.isActive == true) return
        mutableState.update { it.copy(loadError = null) }
        observation = screenModelScope.launch {
            try {
                combine(getFeed.subscribe(), sources.catalogueSources) { feeds, catalogue -> feeds to catalogue }
                    .collectLatest { (feeds, catalogue) -> updateRows(feeds, catalogue) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update { it.copy(loadError = e.message ?: e.toString()) }
            }
        }
    }

    private suspend fun updateRows(feeds: List<FeedSavedSearch>, catalogue: List<AnimeCatalogueSource>) {
        val searches = if (feeds.any { it.savedSearch != null }) {
            getFeedSearches.await().associateBy { it.id }
        } else {
            emptyMap()
        }
        val bySource = catalogue.associateBy { it.id }
        val rows = feeds.map { feed ->
            val search = searches[feed.savedSearch]?.takeIf { it.source == feed.source }
            Row(feed, bySource[feed.source], search)
        }
        val active = rows.associateBy { it.feed.id }
        state.value.rows.orEmpty().forEach { old ->
            val next = active[old.feed.id]
            if (next == null || next.source !== old.source || next.search != old.search) {
                requests.remove(old.feed.id)?.cancel()
            }
        }
        // A request can finish while the rows are being rebuilt. Merge with the latest preview.
        mutableState.update { current ->
            val previous = current.rows.orEmpty().associateBy { it.feed.id }
            current.copy(
                rows = rows.map { row ->
                    val old = previous[row.feed.id]
                    if (old != null && old.source === row.source && old.search == row.search) {
                        old.copy(feed = row.feed)
                    } else {
                        row
                    }
                },
            )
        }
        rows.filter { it.feed.id !in requests }.forEach(::reload)
    }

    fun refresh() {
        if (state.value.loadError != null) return start()
        state.value.rows.orEmpty().forEach(::reload)
    }

    fun reload(row: Row) {
        val source = row.source ?: return
        val id = row.feed.id
        requests.remove(id)?.cancel()
        updatePreview(id, AnimePreview())
        requests[id] = screenModelScope.launch {
            val preview = permits.withPermit { remote.preview(source, row.listing) }
            currentCoroutineContext().ensureActive()
            updatePreview(id, preview)
        }
    }

    private fun updatePreview(id: Long, preview: AnimePreview) {
        mutableState.update { state ->
            state.copy(rows = state.rows?.map { if (it.feed.id == id) it.copy(preview = preview) else it })
        }
    }

    fun chooseSource() {
        val available = sources.getVisibleCatalogueSources().sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        mutableState.update { it.copy(available = available, selected = null, searches = null) }
    }

    fun chooseSearch(source: AnimeCatalogueSource) {
        mutableState.update { it.copy(selected = source, searches = null) }
        perform {
            val searches = getSearches.await(source.id)
            mutableState.update { if (it.selected?.id == source.id) it.copy(searches = searches) else it }
        }
    }

    fun dismissPicker() {
        mutableState.update { it.copy(available = null, selected = null, searches = null) }
    }

    fun createFeed(source: AnimeCatalogueSource, search: SavedSearch?) {
        if (search != null && search.source != source.id) return
        if (state.value.contains(source.id, search?.id)) return
        dismissPicker()
        perform {
            val feed = FeedSavedSearch(-1, source.id, search?.id, global = true, feedOrder = 0)
            checkNotNull(insertFeed.await(feed))
        }
    }

    fun removeFeed(feed: FeedSavedSearch) {
        if (feed.global) perform { deleteFeed.await(feed.id) }
    }

    fun changeOrder(feed: FeedSavedSearch, index: Int) {
        if (!feed.global || index !in state.value.rows.orEmpty().indices) return
        perform { check(reorderFeed.changeOrder(feed, index) !is ReorderFeed.Result.InternalError) }
    }

    fun clearError() {
        mutableState.update { it.copy(failed = false) }
    }

    private fun perform(block: suspend () -> Unit) {
        screenModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                dismissPicker()
                mutableState.update { it.copy(failed = true) }
            }
        }
    }
}
