package eu.kanade.tachiyomi.anime.ui.browse

import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import mihon.domain.extension.anime.interactor.AddAnimeExtensionStore
import mihon.domain.extension.anime.interactor.GetAnimeExtensionStores
import mihon.domain.extension.anime.interactor.RemoveAnimeExtensionStore
import mihon.domain.extension.anime.interactor.UpdateAnimeExtensionStores
import mihon.domain.extension.anime.model.AnimeExtensionStore
import mihon.domain.extension.anime.repository.AnimeExtensionStoreRepository
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

internal class AnimeExtensionStoresScreenModelTest : AnimeScreenModelTest() {

    private val stores = MutableStateFlow<List<AnimeExtensionStore>>(emptyList())
    private val repository = mockk<AnimeExtensionStoreRepository> {
        every { getAllAsFlow() } returns stores
        coEvery { refreshAll() } returns Unit
    }
    private val manager = mockk<AnimeExtensionManager> {
        coEvery { findAvailableExtensions() } returns emptyList()
    }

    private fun model() = screenModel {
        AnimeExtensionStoresScreenModel(
            GetAnimeExtensionStores(repository),
            AddAnimeExtensionStore(repository),
            RemoveAnimeExtensionStore(repository),
            UpdateAnimeExtensionStores(repository),
            manager,
        )
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "https://raw.githubusercontent.com/yuzono/anime-repo/repo/index.min.json",
            "https://raw.githubusercontent.com/yuzono/anime-repo/repo/index.pb",
        ],
    )
    fun `create refresh and delete both formats, using the resolved URL for removal`(url: String) {
        val resolved = url.replace("index.min.json", "repo.json")
        val store = AnimeExtensionStore(
            resolved,
            "Yuzono",
            "",
            "key",
            AnimeExtensionStore.Contact("", null),
            resolved != url,
            null,
        )
        coEvery { repository.insert(url) } coAnswers {
            stores.value = listOf(store)
            Result.success(Unit)
        }
        coEvery { repository.remove(resolved) } coAnswers { stores.value = emptyList() }
        val model = model()

        model.editUrl("  $url  ")
        model.state.value.canAdd shouldBe true
        model.createRepo()
        model.state.value.input shouldBe null
        model.state.value.stores shouldBe listOf(store)
        model.refreshRepos()
        model.editUrl(resolved)
        model.state.value.alreadyExists shouldBe true
        model.createRepo()
        model.dismissDialog()
        model.confirmDelete(store)
        model.deleteRepo()
        model.state.value.stores shouldBe emptyList<AnimeExtensionStore>()

        coVerify(exactly = 1) { repository.insert(any()) }
        coVerify(exactly = 1) { repository.refreshAll() }
        coVerify(exactly = 1) { repository.remove(resolved) }
        coVerify(exactly = 3) { manager.findAvailableExtensions() }
    }

    @Test
    fun `refresh prevents concurrent writes and reports an index fetch failure after a successful add`() {
        val url = "https://example.org/index.pb"
        val pending = CompletableDeferred<Unit>()
        coEvery { repository.insert(url) } coAnswers {
            pending.await()
            Result.success(Unit)
        }
        coEvery { manager.findAvailableExtensions() } throws IllegalStateException("Offline")
        val model = model()
        model.editUrl(url)
        model.createRepo()
        model.state.value.processing shouldBe true
        model.state.value.canAdd shouldBe false
        model.createRepo()
        model.refreshRepos()
        model.dismissDialog()
        model.state.value.input shouldBe url
        pending.complete(Unit)
        model.state.value.processing shouldBe false
        model.state.value.input shouldBe null
        model.state.value.error shouldBe "Offline"
        coVerify(exactly = 1) { repository.insert(url) }
        coVerify(exactly = 0) { repository.refreshAll() }
    }

    @Test
    fun `invalid URL and failed store leave the user able to correct the address`() {
        val model = model()
        model.editUrl("file:///not-a-store")
        model.state.value.canAdd shouldBe false
        model.createRepo()
        coVerify(exactly = 0) { repository.insert(any()) }
        val url = "https://example.org/index.pb"
        coEvery { repository.insert(url) } returns Result.failure(IllegalArgumentException("Invalid index"))
        model.editUrl(url)
        model.createRepo()
        model.state.value.error shouldBe "Invalid index"
        model.state.value.input shouldBe url
        model.state.value.processing shouldBe false
        coVerify(exactly = 0) { manager.findAvailableExtensions() }
    }
}
