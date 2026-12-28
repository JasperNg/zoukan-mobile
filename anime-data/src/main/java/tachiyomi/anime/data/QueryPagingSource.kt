package tachiyomi.anime.data

import androidx.paging.PagingSource
import androidx.paging.PagingState
import app.cash.sqldelight.Query
import kotlin.coroutines.cancellation.CancellationException
import kotlin.properties.Delegates

class QueryPagingSource<RowType : Any>(
    val handler: AnimeDatabaseHandler,
    val countQuery: AnimeDatabase.() -> Query<Long>,
    val queryProvider: AnimeDatabase.(Long, Long) -> Query<RowType>,
) : PagingSource<Long, RowType>(), Query.Listener {

    override val jumpingSupported: Boolean = true

    private var currentQuery: Query<RowType>? by Delegates.observable(null) { _, old, new ->
        old?.removeListener(this)
        new?.addListener(this)
    }

    init {
        registerInvalidatedCallback {
            currentQuery = null
        }
    }

    override suspend fun load(params: LoadParams<Long>): LoadResult<Long, RowType> {
        try {
            if (invalid) return LoadResult.Invalid()
            val key = (params.key ?: 0L).coerceAtLeast(0L)
            val loadSize = params.loadSize.toLong()
            val count = handler.awaitOne { countQuery() }

            // A prepend key is the exclusive end of the requested page. Clamp the
            // first page so it cannot overlap the rows already loaded after a jump.
            val limit = if (params is LoadParams.Prepend) minOf(key, loadSize) else loadSize
            val offset = if (params is LoadParams.Prepend) key - limit else key

            val data = handler.awaitList {
                queryProvider(limit, offset)
                    .also { currentQuery = it }
            }
            if (invalid) {
                currentQuery = null
                return LoadResult.Invalid()
            }
            val end = offset + data.size

            return LoadResult.Page(
                data = data,
                prevKey = offset.takeIf { it > 0 },
                nextKey = end.takeIf { data.isNotEmpty() && it < count },
                itemsBefore = offset.toInt(),
                itemsAfter = maxOf(0L, count - end).toInt(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return LoadResult.Error(throwable = e)
        }
    }

    override fun getRefreshKey(state: PagingState<Long, RowType>): Long? {
        return state.anchorPosition?.let { anchorPosition ->
            state.closestPageToPosition(anchorPosition)?.itemsBefore?.toLong()
        }
    }

    override fun queryResultsChanged() {
        invalidate()
    }
}
