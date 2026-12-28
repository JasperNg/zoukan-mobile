package tachiyomi.anime.data

import androidx.paging.PagingConfig
import androidx.paging.PagingSource.LoadParams
import androidx.paging.PagingSource.LoadResult
import androidx.paging.PagingState
import app.cash.sqldelight.Query
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.SAnime
import exh.metadata.metadata.RaisedSearchMetadata
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.anime.data.source.BaseSourcePagingSource
import tachiyomi.anime.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.anime.domain.manga.model.Manga
import tachiyomi.anime.domain.manga.repository.MangaRepository
import tachiyomi.anime.domain.source.model.MetadataAnimesPage
import kotlin.coroutines.cancellation.CancellationException

class PagingTest {
    @Test
    fun `query paging jumps then loads earlier and later rows without overlap and invalidates on write`() = runTest {
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
            AnimeDatabase.Schema.create(driver)
            val database = AnimeDatabaseFactory.create(driver)
            val handler = AndroidAnimeDatabaseHandler(database, driver)
            repeat(7) { id ->
                database.anime_extension_storeQueries.upsert("/$id", "Store $id", "", "key", "/", null, false, null)
            }
            val source = handler.subscribeToPagingSource(
                countQuery = { anime_extension_storeQueries.getCount() },
                queryProvider = { limit, offset ->
                    Query(
                        (limit * 100 + offset).toInt(),
                        arrayOf("extension_store"),
                        driver,
                        "anime_extension_store.sq",
                        "page",
                        "SELECT index_url FROM extension_store ORDER BY index_url LIMIT $limit OFFSET $offset",
                    ) { it.getString(0)!! }
                },
            )
            val middle = source.load(LoadParams.Refresh(2L, 3, true)).shouldBeInstanceOf<LoadResult.Page<Long, String>>()
            middle.data shouldBe listOf("/2", "/3", "/4")
            middle.itemsBefore shouldBe 2
            middle.itemsAfter shouldBe 2
            source.getRefreshKey(PagingState(listOf(middle), 3, PagingConfig(3), 2)) shouldBe 2L

            val before = source.load(LoadParams.Prepend(requireNotNull(middle.prevKey), 3, true))
                .shouldBeInstanceOf<LoadResult.Page<Long, String>>()
            before.prevKey shouldBe null
            before.nextKey shouldBe 2L
            before.data shouldBe listOf("/0", "/1")
            val after = source.load(LoadParams.Append(requireNotNull(middle.nextKey), 3, true))
                .shouldBeInstanceOf<LoadResult.Page<Long, String>>()
            after.prevKey shouldBe 5L
            after.nextKey shouldBe null
            after.data shouldBe listOf("/5", "/6")
            database.anime_extension_storeQueries.delete("/1")
            source.invalid shouldBe true
            source.load(LoadParams.Refresh(null, 3, true)).shouldBeInstanceOf<LoadResult.Invalid<Long, String>>()
        }
    }

    @Test
    fun `retry keeps anime metadata aligned and only excludes URLs persisted by successful pages`() = runTest {
        val catalogue = mockk<AnimeCatalogueSource> { every { id } returns 17L }
        val repository = mockk<MangaRepository>()
        var failed = false
        coEvery { repository.insertNetworkManga(any(), any()) } coAnswers {
            if (!failed) {
                failed = true
                error("Transient write error")
            }
            firstArg<List<Manga>>()
        }
        val source = object : BaseSourcePagingSource(catalogue, NetworkToLocalManga(repository)) {
            override suspend fun requestNextPage(currentPage: Int): AnimesPage = throw CancellationException()
        }
        val first = SAnime(url = "/first", title = "First")
        val second = SAnime(url = "/second", title = "Second")
        val metadata = List(3) { mockk<RaisedSearchMetadata>() }
        val page = MetadataAnimesPage(listOf(first, first, second), true, metadata, nextKey = 4L)
        val params = LoadParams.Refresh<Long>(null, 3, false)
        runCatching { source.getPageLoadResult(params, page) }.exceptionOrNull().shouldBeInstanceOf<IllegalStateException>()
        val saved = source.getPageLoadResult(params, page)
        saved.nextKey shouldBe 4L
        saved.data.map { it.first.url } shouldBe listOf("/first", "/second")
        saved.data.map { it.second } shouldBe listOf(metadata.first(), metadata.last())
        val next = source.getPageLoadResult(LoadParams.Append(4L, 3, false), AnimesPage(listOf(first), false))
        next.data shouldBe emptyList()
        next.nextKey shouldBe null
        runCatching { source.load(params) }.exceptionOrNull().shouldBeInstanceOf<CancellationException>()
    }
}
