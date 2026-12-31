package eu.kanade.tachiyomi.anime

import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import eu.kanade.tachiyomi.anime.source.AndroidAnimeSourceManager
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.source.model.StubSource
import tachiyomi.anime.domain.source.repository.StubSourceRepository
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.source.local.entries.anime.LocalAnimeSource

class AnimeSourceManagerTest {
    @Test
    fun `saved labels publish even while installed discovery is stalled`() = runTest {
        val local = mockk<LocalAnimeSource> { every { id } returns LocalAnimeSource.ID }
        val saved = MutableSharedFlow<List<StubSource>>()
        val extensions = mockk<AnimeExtensionManager> {
            every { isInitialized } returns MutableStateFlow(false)
            every { getSourceData(18) } returns null
        }
        val repository = mockk<StubSourceRepository> { every { subscribeAll() } returns saved }
        val manager = AndroidAnimeSourceManager(local, extensions, repository, mockk(), mockk(), { _, _ -> }, backgroundScope)
        val labels = mutableListOf<String>()
        backgroundScope.launch { manager.catalogueSources.collect { labels += manager.getOrStub(18).name } }
        testScheduler.runCurrent()
        saved.emit(listOf(StubSource(18, "en", "Saved")))
        testScheduler.runCurrent()
        labels shouldBe listOf("", "Saved")
        manager.stubsLoaded.value shouldBe true
        manager.isInitialized.value shouldBe false
    }

    @Test
    fun `source discovery keeps local ID, remembers renamed sources and falls back to their stub on uninstall`() = runTest {
        val remote = mockk<AnimeHttpSource> {
            every { name } returns "Current"
            every { lang } returns "en"
            every { id } returns 18L
        }
        val local = mockk<LocalAnimeSource> {
            every { id } returns LocalAnimeSource.ID
            every { lang } returns "other"
        }
        val extension = mockk<AnimeExtension.Installed> { every { sources } returns listOf(remote) }
        val installed = MutableStateFlow(listOf(extension))
        val extensions = mockk<AnimeExtensionManager> {
            every { installedExtensionsFlow } returns installed
            every { isInitialized } returns MutableStateFlow(true)
            every { getSourceData(87) } returns StubSource(87, "fr", "Available")
            every { getSourceData(100) } returns null
        }
        val stubs = mockk<StubSourceRepository>(relaxUnitFun = true) {
            every { subscribeAll() } returns flowOf(listOf(StubSource(18, "en", "Previous")))
        }
        val prefs = mockk<AnimeSourcePreferences> {
            every { enabledLanguages() } returns InMemoryPreference("lang", null, setOf("en"))
            every { disabledAnimeSources() } returns InMemoryPreference("hidden", null, setOf("18"))
        }
        val renamed = mutableListOf<Pair<String, String>>()
        val manager = AndroidAnimeSourceManager(
            local,
            extensions,
            stubs,
            prefs,
            mockk(),
            renameSource = { from, to -> renamed += from.name to to.name },
            scope = backgroundScope,
        )
        manager.get(0) shouldBeSameInstanceAs local
        manager.isInitialized.first { it }
        manager.get(18) shouldBeSameInstanceAs remote
        manager.getOnlineSources() shouldBe listOf(remote)
        manager.getVisibleCatalogueSources() shouldBe listOf(local)
        manager.getOrStub(87).name shouldBe "Available"
        manager.getOrStub(100).shouldBeInstanceOf<StubSource>()
        coVerify(exactly = 1) { stubs.upsertStubSource(18, "en", "Current") }
        renamed shouldBe listOf("Previous" to "Current")

        installed.value = emptyList()
        manager.catalogueSources.first { it.size == 1 }
        manager.get(18) shouldBe null
        manager.getOrStub(18).name shouldBe "Current"
        manager.getStubSources().single().id shouldBe 18L
    }
}
