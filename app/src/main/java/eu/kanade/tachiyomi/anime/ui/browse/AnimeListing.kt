package eu.kanade.tachiyomi.anime.ui.browse

import androidx.paging.PagingSource
import androidx.paging.PagingState
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import tachiyomi.anime.data.source.NoResultsException
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.source.interactor.GetRemoteManga
import tachiyomi.anime.domain.source.model.SavedSearch
import xyz.nulldev.ts.api.http.serializer.FilterSerializer

/** Keep a snapshot of the applied filters. An extension can mutate its filter objects while editing. */
data class AnimeListing(
    val query: String = GetRemoteManga.QUERY_POPULAR,
    val filtersJson: String? = null,
    val savedSearchId: Long? = null,
) {
    val isSearch get() = query != GetRemoteManga.QUERY_POPULAR && query != GetRemoteManga.QUERY_LATEST

    fun filters(source: AnimeCatalogueSource): AnimeFilterList {
        val filters = source.getFilterList()
        if (filtersJson != null) {
            FilterSerializer().deserialize(filters, Json.parseToJsonElement(filtersJson).jsonArray)
        }
        return filters
    }

    companion object {
        fun from(search: SavedSearch) = AnimeListing(search.query.orEmpty(), search.filtersJson, search.id)

        fun search(query: String, filters: AnimeFilterList) = AnimeListing(
            query.trim(),
            filters.takeIf { it.isNotEmpty() }?.let { FilterSerializer().serialize(it).toString() },
        )
    }
}

data class AnimePreview(
    val entries: List<Anime>? = null,
    val error: String? = null,
)

/**
 * Delay extension calls until load so stale filters, missing sources and legacy extension methods
 * produce a retryable row or page error. Both the full catalogue and previews use the repository's
 * URL deduplication and network-to-database conversion.
 */
internal class AnimeCataloguePagingSource(
    remote: GetRemoteManga,
    source: AnimeCatalogueSource,
    listing: AnimeListing,
) : PagingSource<Long, Anime>() {
    private val delegate by lazy {
        val filters = if (listing.isSearch) listing.filters(source) else AnimeFilterList()
        remote(source.id, listing.query, filters)
    }

    // Each extension keeps its own pagination state and starts at the first page on refresh.
    override fun getRefreshKey(state: PagingState<Long, Anime>): Long? = null

    override suspend fun load(params: LoadParams<Long>): LoadResult<Long, Anime> = withContext(Dispatchers.IO) {
        try {
            when (val result = delegate.load(params)) {
                is LoadResult.Page -> LoadResult.Page(
                    data = result.data.map { it.first },
                    prevKey = result.prevKey,
                    nextKey = result.nextKey,
                )
                is LoadResult.Error -> LoadResult.Error(result.throwable)
                is LoadResult.Invalid -> LoadResult.Invalid()
            }
        } catch (e: Throwable) {
            e.throwIfUnrecoverable()
            LoadResult.Error(e)
        }
    }
}

internal fun Throwable.throwIfUnrecoverable() {
    if (this is CancellationException || this is VirtualMachineError || this is ThreadDeath) throw this
}

internal suspend fun GetRemoteManga.preview(source: AnimeCatalogueSource, listing: AnimeListing): AnimePreview {
    val paging = AnimeCataloguePagingSource(this, source, listing)
    val params = PagingSource.LoadParams.Refresh<Long>(null, 25, false)
    return when (val result = paging.load(params)) {
        is PagingSource.LoadResult.Page -> AnimePreview(entries = result.data)
        is PagingSource.LoadResult.Invalid -> AnimePreview(entries = emptyList())
        is PagingSource.LoadResult.Error -> {
            val error = result.throwable
            error.throwIfUnrecoverable()
            if (error is NoResultsException) {
                AnimePreview(entries = emptyList())
            } else {
                AnimePreview(error = error.message ?: error.toString())
            }
        }
    }
}
