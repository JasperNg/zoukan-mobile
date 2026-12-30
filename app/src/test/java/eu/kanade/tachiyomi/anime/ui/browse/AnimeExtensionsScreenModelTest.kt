package eu.kanade.tachiyomi.anime.ui.browse

import eu.kanade.domain.anime.extension.interactor.GetAnimeExtensionLanguages
import eu.kanade.domain.anime.extension.interactor.GetAnimeExtensionsByType
import eu.kanade.domain.anime.extension.interactor.RefreshAnimeExtensionStores
import eu.kanade.domain.anime.extension.model.AnimeExtensions
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import eu.kanade.tachiyomi.extension.model.InstallStep
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test

internal class AnimeExtensionsScreenModelTest : AnimeScreenModelTest() {
    private val available = mockk<AnimeExtension.Available> {
        every { pkgName } returns "pkg.available"
        every { name } returns "Source"
    }
    private val installed = mockk<AnimeExtension.Installed> {
        every { pkgName } returns "pkg.installed"
    }
    private val untrusted = mockk<AnimeExtension.Untrusted> {
        every { pkgName } returns "pkg.untrusted"
    }
    private val manager = mockk<AnimeExtensionManager>(relaxUnitFun = true) {
        every { availableExtensionsFlow } returns MutableStateFlow(emptyList())
        coEvery { findAvailableExtensions() } returns emptyList()
    }
    private val refresh = mockk<RefreshAnimeExtensionStores> {
        coEvery { this@mockk.invoke() } returns Unit
    }
    private val preferences = mockk<AnimeSourcePreferences> {
        every { enabledLanguages().changes() } returns flowOf(setOf("en"))
    }

    @Test
    fun `dismissing an action error leaves the failed subscription retryable`() {
        val getLanguages = mockk<GetAnimeExtensionLanguages> {
            every { subscribe() } returns flow { error("offline") } andThen flowOf(listOf("en"))
        }
        val model = screenModel {
            AnimeExtensionsScreenModel(
                manager = manager,
                getExtensions = mockk {
                    every { subscribe() } returns flowOf(AnimeExtensions(emptyList(), emptyList(), emptyList(), emptyList()))
                },
                getLanguages = getLanguages,
                preferences = preferences,
                refreshStores = refresh,
            )
        }
        model.clearError()
        model.state.value.loadError shouldBe "offline"
        model.state.value.extensions shouldBe null
        model.retry()
        model.state.value.loadError shouldBe null
        model.state.value.languages shouldBe listOf("en")
        (model.state.value.extensions != null) shouldBe true
        verify(exactly = 2) { getLanguages.subscribe() }
    }

    private fun model() = screenModel {
        AnimeExtensionsScreenModel(
            manager = manager,
            getExtensions = mockk<GetAnimeExtensionsByType> {
                every { subscribe() } returns flowOf(
                    AnimeExtensions(listOf(installed), emptyList(), listOf(available), listOf(untrusted)),
                )
            },
            getLanguages = mockk<GetAnimeExtensionLanguages> {
                every { subscribe() } returns flowOf(listOf("en", "ja"))
            },
            preferences = preferences,
            refreshStores = refresh,
        )
    }

    @Test
    fun `initial loading waits for the tab and explicit refresh updates store metadata`() {
        val model = model()
        coVerify(exactly = 0) { manager.findAvailableExtensions() }
        model.load()
        model.load()
        coVerify(exactly = 1) { manager.findAvailableExtensions() }
        model.refresh()
        coVerify(exactly = 1) { refresh() }
        model.state.value.refreshing shouldBe false
        model.state.value.languages shouldBe listOf("en", "ja")
        model.state.value.enabledLanguages shouldBe setOf("en")
    }

    @Test
    fun `a package cannot be installed twice while pending and each action reaches the manager`() =
        runBlocking<Unit> {
            val finish = CompletableDeferred<Unit>()
            val removed = CompletableDeferred<Unit>()
            val trusted = CompletableDeferred<Unit>()
            every { manager.installExtension(available) } returns flow {
                finish.await()
                emit(InstallStep.Downloading)
                emit(InstallStep.Installed)
            }
            every { manager.updateExtension(installed) } returns flowOf(InstallStep.Installing, InstallStep.Installed)
            every { manager.uninstallExtension(installed) } answers {
                removed.complete(Unit)
            }
            coEvery { manager.trust(untrusted) } coAnswers {
                trusted.complete(Unit)
            }
            val model = model()
            model.install(available)
            model.install(available)
            model.state.value.installs[available.pkgName] shouldBe InstallStep.Pending
            model.cancel(available)
            verify(exactly = 1) { manager.cancelInstallUpdateExtension(available) }
            model.state.value.installs.isEmpty() shouldBe true
            finish.complete(Unit)
            model.install(installed)
            model.trust(untrusted)
            model.uninstall(installed)
            withTimeout(10000) {
                removed.await()
                trusted.await()
            }
            verify(exactly = 1) { manager.installExtension(available) }
            verify(exactly = 1) { manager.updateExtension(installed) }
            model.state.value.installs.isEmpty() shouldBe true
        }
}
