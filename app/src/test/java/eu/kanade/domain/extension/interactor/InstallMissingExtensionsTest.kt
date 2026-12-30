// KMK -->
package eu.kanade.domain.extension.interactor

import eu.kanade.domain.anime.extension.interactor.RefreshAnimeExtensionStores
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.InstallStep
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class InstallMissingExtensionsTest {
    private val manga = mockk<ExtensionManager>(relaxed = true)
    private val anime = mockk<AnimeExtensionManager>()
    private val refreshManga = mockk<RefreshExtensionStores>(relaxed = true)
    private val refreshAnime = mockk<RefreshAnimeExtensionStores>(relaxed = true)
    private val resolver = mockk<GetMissingLibraryExtensions>()
    private val installer = InstallMissingExtensions(manga, anime, refreshManga, refreshAnime, resolver)
    private val book = InstallableMissingExtension.Manga(mangaPackage("book", 1, 1), mapOf(1L to "Book"))
    private val show = InstallableMissingExtension.Anime(animePackage(1), mapOf(4L to "Show"))

    @Test
    fun `installs serially and reports a failure without aborting the next package`() = runTest {
        val order = mutableListOf<String>()
        every { manga.installExtension(any()) } returns flow {
            order += "start"
            installer.progress.value shouldBe MissingInstallProgress(1, 2, "book", isRunning = true)
            emit(InstallStep.Downloading)
            order += "failed"
            emit(InstallStep.Error)
        }
        every { anime.installExtension(any()) } returns flow {
            order += "next"
            installer.progress.value.current shouldBe 2
            installer.progress.value.failedPackages shouldBe listOf("book")
            emit(InstallStep.Installed)
        }
        installer.install(listOf(book, book, show)) shouldBe MissingInstallProgress(2, 2, "Anime", 1, listOf("book"))
        order shouldBe listOf("start", "failed", "next")
    }

    @Test
    fun `cancelling collection cancels the active package and skips remaining packages`() = runTest {
        val started = CompletableDeferred<Unit>()
        every { manga.installExtension(any()) } returns flow {
            started.complete(Unit)
            awaitCancellation()
        }
        val job = launch { installer.install(listOf(book, show)) }
        started.await()
        job.cancelAndJoin()
        installer.progress.value.isRunning shouldBe false
        verify { manga.cancelInstallUpdateExtension(book.extension) }
        verify(exactly = 0) { anime.installExtension(any()) }
    }

    @Test
    fun `restore forwards each scope and refreshes only the selected stores`() = runTest {
        val options = RestoreOptions(installMissingExtensions = true)
        RestoreOptions.fromBooleanArray(options.asBooleanArray()) shouldBe options
        RestoreOptions.fromBooleanArray(options.asBooleanArray().copyOf(7)).installMissingExtensions shouldBe false
        every { manga.installExtension(any()) } returns flowOf(InstallStep.Installed)
        every { anime.installExtension(any()) } returns flowOf(InstallStep.Installed)
        coEvery { anime.findAvailableExtensions() } returns emptyList()
        val scopes = mapOf(
            RestoreScope.MANGA_ONLY to listOf(book),
            RestoreScope.ANIME_ONLY to listOf(show),
            RestoreScope.UNIFIED to listOf(book, show),
        )
        for ((scope, list) in scopes) {
            coEvery { resolver.await(scope) } returns MissingExtensionsResult(list)
            installer.afterRestore(scope) shouldBe MissingInstallSummary(list.size, 0)
            installer.progress.value.currentName shouldBe list.last().name
        }
        coVerify(exactly = 2) { manga.findAvailableExtensions() }
        coVerify(exactly = 2) { anime.findAvailableExtensions() }
        coVerify(exactly = 0) { refreshManga() }
        coVerify(exactly = 0) { refreshAnime() }
        verify(exactly = 2) { manga.installExtension(any()) }
        verify(exactly = 2) { anime.installExtension(any()) }
    }
}
// KMK <--
