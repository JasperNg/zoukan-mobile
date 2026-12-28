package eu.kanade.tachiyomi.anime.ui.browse

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.cachedIn
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.domain.anime.interactor.UpdateAnime
import eu.kanade.tachiyomi.anime.preferences.AnimeLibraryPreferences
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.category.interactor.GetCategories
import tachiyomi.anime.domain.category.interactor.SetMangaCategories
import tachiyomi.anime.domain.category.model.Category
import tachiyomi.anime.domain.chapter.interactor.SetMangaDefaultChapterFlags
import tachiyomi.anime.domain.manga.interactor.GetFavorites
import tachiyomi.anime.domain.manga.model.AnimeUpdate
import tachiyomi.anime.domain.season.interactor.SetAnimeDefaultSeasonFlags
import tachiyomi.anime.domain.source.interactor.DeleteSavedSearchById
import tachiyomi.anime.domain.source.interactor.GetRemoteManga
import tachiyomi.anime.domain.source.interactor.GetSavedSearchBySourceId
import tachiyomi.anime.domain.source.interactor.InsertSavedSearch
import tachiyomi.anime.domain.source.model.SavedSearch
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class BrowseAnimeSourceScreenModel(
    private val sourceId: Long,
    query: String? = null,
    savedSearchId: Long? = null,
    private val sources: AnimeSourceManager = Injekt.get(),
    private val getRemote: GetRemoteManga = Injekt.get(),
    private val getSearches: GetSavedSearchBySourceId = Injekt.get(),
    private val insertSearch: InsertSavedSearch = Injekt.get(),
    private val deleteSearch: DeleteSavedSearchById = Injekt.get(),
    private val favorites: GetFavorites = Injekt.get(),
    private val updateAnime: UpdateAnime = Injekt.get(),
    private val episodeFlags: SetMangaDefaultChapterFlags = Injekt.get(),
    private val seasonFlags: SetAnimeDefaultSeasonFlags = Injekt.get(),
    private val categories: GetCategories = Injekt.get(),
    private val setCategories: SetMangaCategories = Injekt.get(),
    private val preferences: AnimeLibraryPreferences = Injekt.get(),
) : StateScreenModel<BrowseAnimeSourceScreenModel.State>(State()) {

    data class State(
        val source: AnimeCatalogueSource? = null,
        val loading: Boolean = true,
        val listing: AnimeListing? = null,
        val toolbarQuery: String? = null,
        val filterDraft: AnimeFilterList? = null,
        val filterQuery: String? = null,
        val savedSearches: List<SavedSearch> = emptyList(),
        val favorites: Set<Long>? = null,
        val selection: Map<Long, Anime>? = null,
        val adding: Boolean = false,
        val categoryOptions: List<Category>? = null,
        val error: String? = null,
    ) {
        fun isFavorite(anime: Anime) = favorites?.contains(anime.id) ?: anime.favorite
    }

    init {
        screenModelScope.launch {
            if (sources.get(sourceId) == null) sources.isInitialized.first { it }
            val source = sources.get(sourceId) as? AnimeCatalogueSource
            mutableState.update { it.copy(source = source, loading = false) }
            if (source == null) return@launch
            getSearches.subscribe(sourceId).catch { error ->
                mutableState.update { it.copy(error = error.message ?: error.toString()) }
                emit(emptyList())
            }.collect { searches ->
                mutableState.update {
                    val sorted = searches.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { search -> search.name })
                    val listing = it.listing ?: searches.find { search -> search.id == savedSearchId }
                        ?.let(AnimeListing::from)
                        ?: AnimeListing(query ?: GetRemoteManga.QUERY_POPULAR)
                    it.copy(
                        listing = listing,
                        toolbarQuery = if (it.listing == null && listing.isSearch) listing.query else it.toolbarQuery,
                        savedSearches = sorted,
                    )
                }
            }
        }
        screenModelScope.launch {
            favorites.subscribe(sourceId).catch { error ->
                mutableState.update { it.copy(error = error.message ?: error.toString()) }
            }.collect { entries ->
                val ids = entries.mapTo(mutableSetOf()) { it.id }
                mutableState.update { it.copy(favorites = ids, selection = it.selection?.minus(ids)) }
            }
        }
    }

    val results = state.map { it.listing }
        .filterNotNull()
        .distinctUntilChanged()
        .flatMapLatest { listing ->
            val source = requireNotNull(state.value.source)
            Pager(PagingConfig(pageSize = 25, enablePlaceholders = false)) {
                AnimeCataloguePagingSource(getRemote, source, listing)
            }.flow
        }
        .cachedIn(screenModelScope)

    fun editQuery(text: String?) {
        mutableState.update { it.copy(toolbarQuery = text) }
    }

    fun show(listing: AnimeListing) {
        mutableState.update {
            it.copy(listing = listing, toolbarQuery = listing.query.takeIf { listing.isSearch }, selection = null)
        }
    }

    fun search(query: String) {
        val filters = state.value.listing?.filtersJson
        show(AnimeListing(query.trim(), filters))
    }

    fun editFilters(reset: Boolean = false) {
        val current = state.value
        val source = current.source ?: return
        perform {
            val draft = withContext(Dispatchers.IO) {
                if (reset) source.getFilterList() else (current.listing ?: AnimeListing()).filters(source)
            }
            mutableState.update {
                it.copy(filterDraft = draft, filterQuery = it.filterQuery ?: it.toolbarQuery.orEmpty())
            }
        }
    }

    fun editFilterQuery(query: String) {
        mutableState.update { it.copy(filterQuery = query) }
    }

    fun dismissFilters() {
        mutableState.update { it.copy(filterDraft = null, filterQuery = null) }
    }

    fun applyFilters(filters: AnimeFilterList) {
        perform {
            val current = state.value
            show(AnimeListing.search(current.filterQuery ?: current.toolbarQuery.orEmpty(), filters))
            dismissFilters()
        }
    }

    fun applySavedSearch(search: SavedSearch) {
        if (search.source == sourceId) show(AnimeListing.from(search))
    }

    fun saveSearch(name: String, filters: AnimeFilterList? = null) {
        val current = state.value
        val label = name.trim()
        if (label.isBlank() || current.savedSearches.any { it.name == label }) return
        val query = (current.filterQuery ?: current.toolbarQuery.orEmpty()).trim()
        perform {
            val listing = if (filters == null) {
                AnimeListing(query, current.listing?.filtersJson)
            } else {
                AnimeListing.search(query, filters)
            }
            val id = insertSearch.await(
                SavedSearch(-1, sourceId, label, query.ifBlank { null }, listing.filtersJson),
            )
            checkNotNull(id)
            show(listing.copy(savedSearchId = id))
            dismissFilters()
        }
    }

    fun deleteSearch(id: Long) {
        if (state.value.savedSearches.none { it.id == id }) return
        perform {
            deleteSearch.await(id)
            mutableState.update {
                if (it.listing?.savedSearchId == id) it.copy(listing = it.listing.copy(savedSearchId = null)) else it
            }
        }
    }

    fun startSelection() {
        mutableState.update { it.copy(selection = emptyMap()) }
    }

    fun clearSelection() {
        if (!state.value.adding) mutableState.update { it.copy(selection = null, categoryOptions = null) }
    }

    fun toggle(anime: Anime) {
        mutableState.update {
            if (!anime.canAdd(it) || it.adding) return@update it
            val selected = it.selection.orEmpty()
            val next = if (anime.id in selected) selected - anime.id else selected + (anime.id to anime)
            it.copy(selection = next.takeIf { items -> items.isNotEmpty() })
        }
    }

    fun selectAll(entries: List<Anime>, invert: Boolean = false) {
        mutableState.update { current ->
            if (current.adding) return@update current
            val selection = entries.filter { it.canAdd(current) && (!invert || it.id !in current.selection.orEmpty()) }
            current.copy(selection = selection.associateBy { it.id })
        }
    }

    private fun Anime.canAdd(state: State) = id > 0 && source == sourceId && !state.isFavorite(this)

    fun addFavorites() {
        if (state.value.selection.isNullOrEmpty() || state.value.adding) return
        perform {
            val options = categories.await().filterNot { it.isSystemCategory || it.hidden }
            val default = preferences.defaultCategory().get().toLong()
            when {
                options.isEmpty() || default == Category.UNCATEGORIZED_ID -> commitFavorites(emptyList())
                options.any { it.id == default } -> commitFavorites(listOf(default))
                else -> mutableState.update { it.copy(categoryOptions = options) }
            }
        }
    }

    fun dismissCategories() {
        mutableState.update { it.copy(categoryOptions = null) }
    }

    fun commitFavorites(categoryIds: List<Long>) {
        val current = state.value
        val entries = current.selection.orEmpty().values.filter { it.canAdd(current) }
        if (entries.isEmpty() || current.adding) return
        mutableState.update { it.copy(adding = true, categoryOptions = null) }
        perform {
            try {
                entries.forEach { anime ->
                    episodeFlags.await(anime)
                    seasonFlags.await(anime)
                    if (categoryIds.isNotEmpty()) setCategories.await(anime.id, categoryIds)
                }
                val now = System.currentTimeMillis()
                check(updateAnime.awaitAll(entries.map { AnimeUpdate(id = it.id, favorite = true, dateAdded = now) }))
                mutableState.update { it.copy(selection = null) }
            } finally {
                mutableState.update { it.copy(adding = false) }
            }
        }
    }

    fun clearError() {
        mutableState.update { it.copy(error = null) }
    }

    private fun perform(action: suspend () -> Unit) {
        screenModelScope.launch {
            try {
                action()
            } catch (e: Throwable) {
                e.throwIfUnrecoverable()
                mutableState.update { it.copy(error = e.message ?: e.toString()) }
            }
        }
    }
}
