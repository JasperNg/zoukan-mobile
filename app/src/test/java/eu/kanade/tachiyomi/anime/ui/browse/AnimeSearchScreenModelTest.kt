package eu.kanade.tachiyomi.anime.ui.browse

import androidx.paging.PagingSource
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.source.interactor.GetRemoteManga
import tachiyomi.anime.domain.source.model.Source
import tachiyomi.anime.domain.source.repository.SourcePagingSource
import tachiyomi.anime.domain.source.repository.SourceRepository
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.core.common.preference.Preference
import tachiyomi.source.local.entries.anime.LocalAnimeSource

internal class AnimeSearchScreenModelTest : AnimeScreenModelTest() {
    private val english = source(1, "First", "en")
    private val french = source(2, "Second", "fr")
    private val languages = ObservableSet(setOf("en"))
    private val hidden = ObservableSet(emptySet())
    private val pinned = ObservableSet(setOf("2"))
    private val preferences = mockk<AnimeSourcePreferences> {
        every { enabledLanguages() } returns languages
        every { disabledAnimeSources() } returns hidden
        every { pinnedSources() } returns pinned
    }

    @Test
    fun `migration shows only sources with favorites and prioritizes missing sources`() {
        val first = Source(1L, "en", "First", supportsLatest = true, isStub = false)
        val second = first.copy(id = 2, name = "Second")
        val missing = first.copy(id = 3, name = "Missing", isStub = true)
        val counts = MutableStateFlow(listOf(first to 0L, second to 9L, missing to 1L))
        val repository = mockk<SourceRepository> { every { getSourcesWithFavoriteCount() } returns counts }
        val model = screenModel { AnimeMigrateScreenModel(repository) }
        model.state.value.sources shouldBe listOf(missing to 1L, second to 9L)
        counts.value = listOf(missing to 0L, second to 4L, first to 6L)
        model.state.value.sources shouldBe listOf(first to 6L, second to 4L)
    }

    @Test
    fun `source changes preserve local anime across languages and allow hiding and restoring a pinned source`() {
        val local = mockk<LocalAnimeSource> {
            every { id } returns LocalAnimeSource.ID
            every { name } returns "Local"
            every { lang } returns "other"
        }
        val sources = object : AnimeSourceManager by mockk<AnimeSourceManager>() {
            override val catalogueSources = flowOf(listOf(french, english, local))
        }
        val model = screenModel { AnimeSourcesScreenModel(sources, preferences, mockk()) }
        model.state.value.visible shouldBe listOf(english, local)
        model.toggleLanguage("fr")
        model.state.value.visible shouldBe listOf(english, local, french)
        model.toggleSource(2)
        model.state.value.visible shouldBe listOf(english, local)
        model.toggleSource(2)
        model.state.value.pinned shouldBe setOf("2")
        model.togglePin(2)
        model.togglePin(1)
        model.state.value.pinned shouldBe setOf("1")
        model.toggleLanguage("fr")
        model.toggleLanguage("en")
        model.state.value.visible shouldBe listOf(local)
    }

    @Test
    fun `submitting the same query again cancels its previous retry`() = runBlocking<Unit> {
        val manager = mockk<AnimeSourceManager> {
            every { isInitialized } returns MutableStateFlow(true)
            every { getVisibleCatalogueSources() } returns listOf(english)
        }
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val paging = mockk<SourcePagingSource>()
        coEvery { paging.load(any()) } returns PagingSource.LoadResult.Error(IllegalStateException("Offline"))
        val remote = mockk<GetRemoteManga> { every { this@mockk(1, "test", any()) } returns paging }
        val model = screenModel { AnimeGlobalSearchScreenModel("test", manager, preferences, remote) }
        withTimeout(10000) {
            model.state.first { it.results?.singleOrNull()?.preview?.error == "Offline" }
            coEvery { paging.load(any()) } coAnswers {
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }
            model.retry(english)
            started.await()
            coEvery { paging.load(any()) } returns PagingSource.LoadResult.Page(emptyList(), null, null)
            model.search("test")
            cancelled.await()
            model.state.first { it.results?.singleOrNull()?.preview?.entries?.isEmpty() == true }
        }
    }

    @Test
    fun `global search runs sources together, isolates extension errors, and retries only the failed source`() =
        runBlocking {
            val ready = MutableStateFlow(false)
            val manager = mockk<AnimeSourceManager> {
                every { isInitialized } returns ready
                every { getVisibleCatalogueSources() } returns listOf(english, french)
            }
            val englishStarted = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val success = mockk<SourcePagingSource> {
                coEvery { load(any()) } coAnswers {
                    englishStarted.complete(Unit)
                    release.await()
                    PagingSource.LoadResult.Page(
                        listOf(Anime.create().copy(id = 4, source = 1) to null),
                        prevKey = null,
                        nextKey = null,
                    )
                }
            }
            val failure = mockk<SourcePagingSource> {
                coEvery { load(any()) } coAnswers {
                    englishStarted.await()
                    throw NotImplementedError("Unavailable")
                }
            }
            val repository = mockk<SourceRepository> {
                every { search(1, "space", any()) } returns success
                every { search(2, "space", any()) } returns failure
            }
            val model = screenModel {
                AnimeGlobalSearchScreenModel(" space ", manager, preferences, GetRemoteManga(repository))
            }
            model.state.value.results shouldBe null
            ready.value = true
            withTimeout(10000) {
                val waiting = model.state.first { it.results?.firstOrNull()?.preview?.error == "Unavailable" }
                waiting.results?.map { it.source.id } shouldBe listOf(2L, 1L)
                waiting.results?.last()?.preview?.entries shouldBe null
                release.complete(Unit)
                model.state.first { it.results?.last()?.preview?.entries?.singleOrNull()?.id == 4L }
                coEvery { failure.load(any()) } returns PagingSource.LoadResult.Page(emptyList(), null, null)
                model.retry(french)
                model.state.first { it.results?.firstOrNull()?.preview?.entries?.isEmpty() == true }
            }
            coVerify(exactly = 1) { success.load(any()) }
            coVerify(exactly = 2) { failure.load(any()) }
        }

    private fun source(sourceId: Long, title: String, language: String) = mockk<AnimeCatalogueSource> {
        every { id } returns sourceId
        every { name } returns title
        every { lang } returns language
        every { getFilterList() } returns AnimeFilterList()
    }

    private class ObservableSet(initial: Set<String>) : Preference<Set<String>> by
    InMemoryPreference("test", initial, initial) {
        private val values = MutableStateFlow(initial)
        override fun get() = values.value
        override fun changes() = values
        override fun set(value: Set<String>) {
            values.value = value
        }
    }
}
