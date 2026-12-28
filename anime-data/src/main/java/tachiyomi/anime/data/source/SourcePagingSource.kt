package tachiyomi.anime.data.source

import androidx.paging.PagingState
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import exh.log.xLogE
import exh.metadata.metadata.RaisedSearchMetadata
import mihon.anime.domain.manga.model.toDomainManga
import tachiyomi.anime.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.anime.domain.manga.model.Manga
import tachiyomi.anime.domain.source.model.MetadataAnimesPage
import tachiyomi.anime.domain.source.repository.SourcePagingSource
import tachiyomi.core.common.util.QuerySanitizer.sanitize
import tachiyomi.core.common.util.lang.withIOContext
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.coroutines.cancellation.CancellationException

class SourceSearchPagingSource(
    source: AnimeCatalogueSource,
    private val query: String,
    private val filters: AnimeFilterList,
) : BaseSourcePagingSource(source) {
    override suspend fun requestNextPage(currentPage: Int): AnimesPage {
        return source.getSearchAnime(currentPage, query.sanitize(), filters)
    }
}

class SourcePopularPagingSource(source: AnimeCatalogueSource) : BaseSourcePagingSource(source) {
    override suspend fun requestNextPage(currentPage: Int): AnimesPage {
        return source.getPopularAnime(currentPage)
    }
}

class SourceLatestPagingSource(source: AnimeCatalogueSource) : BaseSourcePagingSource(source) {
    override suspend fun requestNextPage(currentPage: Int): AnimesPage {
        return source.getLatestUpdates(currentPage)
    }
}

abstract class BaseSourcePagingSource(
    protected val source: AnimeCatalogueSource,
    protected val networkToLocalManga: NetworkToLocalManga = Injekt.get(),
) : SourcePagingSource() {

    protected val seenManga = hashSetOf<String>()

    abstract suspend fun requestNextPage(currentPage: Int): AnimesPage

    override suspend fun load(
        params: LoadParams<Long>,
    ): LoadResult<Long, /*SY --> */ Pair<Manga, RaisedSearchMetadata?>/*SY <-- */> {
        val page = params.key ?: 1

        return try {
            val mangasPage = withIOContext {
                requestNextPage(page.toInt())
                    .takeIf { it.mangas.isNotEmpty() }
                    ?: throw NoResultsException()
            }

            // SY -->
            getPageLoadResult(params, mangasPage)
            // SY <--
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            xLogE("${this::class.simpleName}: Failed to load paging source", e)
            LoadResult.Error(e)
        }
    }

    // SY -->
    open suspend fun getPageLoadResult(
        params: LoadParams<Long>,
        mangasPage: AnimesPage,
    ): LoadResult.Page<Long, /*SY --> */ Pair<Manga, RaisedSearchMetadata?>/*SY <-- */> {
        val page = params.key ?: 1

        val metadataPage = mangasPage as? MetadataAnimesPage
        val newUrls = hashSetOf<String>()
        val pairs = mangasPage.animes.mapIndexedNotNull { index, anime ->
            if (anime.url in seenManga || !newUrls.add(anime.url)) return@mapIndexedNotNull null
            anime.toDomainManga(source.id) to metadataPage?.mangasMetadata?.getOrNull(index)
        }
        val manga = networkToLocalManga(pairs.map { it.first }).zip(pairs.map { it.second })
        // A failed write must leave the same results available when Paging retries.
        seenManga.addAll(newUrls)

        return LoadResult.Page(
            data = manga,
            prevKey = null,
            nextKey = if (mangasPage.hasNextPage) metadataPage?.nextKey ?: (page + 1) else null,
        )
    }
    // SY <--

    override fun getRefreshKey(
        state: PagingState<Long, /*SY --> */ Pair<Manga, RaisedSearchMetadata?>/*SY <-- */>,
    ): Long? {
        return state.anchorPosition?.let { anchorPosition ->
            val anchorPage = state.closestPageToPosition(anchorPosition)
            anchorPage?.prevKey ?: anchorPage?.nextKey
        }
    }
}

class NoResultsException : Exception()
