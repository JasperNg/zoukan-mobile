// KMK -->
package eu.kanade.domain.extension.interactor

import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import eu.kanade.tachiyomi.data.backup.restore.merge.BackupMerger
import eu.kanade.tachiyomi.data.backup.restore.merge.FakeAnimeStore
import eu.kanade.tachiyomi.data.backup.restore.merge.FakeMangaStore
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import eu.kanade.tachiyomi.extension.model.Extension
import exh.source.MERGED_SOURCE_ID
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.interactor.GetFavorites
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.model.StubSource
import tachiyomi.domain.source.repository.StubSourceRepository
import tachiyomi.anime.domain.manga.interactor.GetFavorites as GetAnimeFavorites
import tachiyomi.anime.domain.manga.model.Manga as Anime

class GetMissingLibraryExtensionsTest {
    @Test
    fun `a backup is the only source of both store catalogs and favorites on a fresh install`() = runTest {
        val fire = 6084907896154116083L
        val pahe = 9163675745699695675L
        val books = FakeMangaStore()
        val shows = FakeAnimeStore()
        val manga = mockk<ExtensionManager>()
        val anime = mockk<AnimeExtensionManager>()
        val favorites = mockk<GetFavorites>()
        val animeFavorites = mockk<GetAnimeFavorites>()
        coEvery { favorites.await() } answers { books.rows.keys.map { Manga.create().copy(source = it.source) } }
        coEvery { animeFavorites.await() } answers { shows.rows.keys.map { Anime.create().copy(source = it.source) } }
        val resolver = GetMissingLibraryExtensions(manga, anime, favorites, animeFavorites, mockk(), mockk())
        val installer = InstallMissingExtensions(manga, anime, mockk(), mockk(), resolver)
        val mangaCatalog = mutableListOf<Extension.Available>()
        val animeCatalog = MutableStateFlow(emptyList<AnimeExtension.Available>())
        every { manga.currentAvailable() } returns mangaCatalog
        every { manga.currentInstalled() } returns emptyList()
        every { manga.currentUntrusted() } returns emptyList()
        every { anime.isInitialized } returns MutableStateFlow(true)
        every { anime.installedExtensionsFlow } returns MutableStateFlow(emptyList())
        every { anime.availableExtensionsFlow } returns animeCatalog
        every { anime.untrustedExtensionsFlow } returns MutableStateFlow(emptyList())
        val kei = BackupExtensionStore("https://books.example/index.pb", "Keiyoushi", signingKey = "a", contactWebsite = "")
        val yuzono = BackupExtensionStore("https://anime.example/index.min.json", "Yuzono", signingKey = "b", contactWebsite = "")
        coEvery { manga.findAvailableExtensions() } answers {
            mangaCatalog += books.stores().filter { it == kei }.map { mangaPackage("MangaFire", 1, fire) }
        }
        coEvery { anime.findAvailableExtensions() } answers {
            animeCatalog.value = shows.stores().filter { it == yuzono }.map {
                animePackage(1).copy(
                    pkgName = "AnimePahe",
                    sources = listOf(AnimeExtension.Available.AnimeSource(pahe, "en", "AnimePahe", "")),
                )
            }
            animeCatalog.value
        }
        books.stores().isEmpty() shouldBe true
        shows.stores().isEmpty() shouldBe true
        val backup = Backup(
            backupManga = listOf(BackupManga(fire, "/fire", "Book")),
            backupAnime = listOf(BackupAnime(pahe, "/pahe", "Show")),
            backupExtensionStores = listOf(kei),
            backupAnimeExtensionStores = listOf(yuzono),
        )
        BackupMerger({ books }, { shows }).restore(backup, RestoreScope.UNIFIED, RestoreOptions(installMissingExtensions = true))
        books.stores().single() shouldBe kei
        shows.stores().single() shouldBe yuzono
        installer.refresh(RestoreScope.UNIFIED, updateMetadata = false)
        resolver.await().installable.map { it.pkgName } shouldBe listOf("MangaFire", "AnimePahe")
    }

    @Test
    fun `groups matching sources by latest package and separates trust from unavailable`() = runTest {
        val manga = mockk<ExtensionManager>()
        val anime = mockk<AnimeExtensionManager>()
        val favorites = mockk<GetFavorites>()
        val animeFavorites = mockk<GetAnimeFavorites>()
        val stubs = mockk<StubSourceRepository>()
        val resolver = GetMissingLibraryExtensions(manga, anime, favorites, animeFavorites, stubs, mockk())
        val library = listOf(0L, MERGED_SOURCE_ID, 1L, 1L, 2L, 3L, 4L, 5L)
        coEvery { favorites.await() } returns library.map { Manga.create().copy(source = it) }
        coEvery { animeFavorites.await() } returns listOf(0L, 4L).map { Anime.create().copy(source = it) }
        coEvery { stubs.getStubSource(5L) } returns StubSource(5L, "en", "From backup")
        val installed = mockk<Extension.Installed> { every { sources } returns listOf(mockk { every { id } returns 4L }) }
        every { manga.currentInstalled() } returns listOf(installed)
        every { manga.currentAvailable() } returns listOf(
            mangaPackage("split", 1, 1),
            mangaPackage("split", 3, 1, 2),
            mangaPackage("blocked", 1, 3),
            mangaPackage("unrelated", 2, 9),
        )
        every { manga.currentUntrusted() } returns listOf(Extension.Untrusted("Blocked", "blocked", "1", 1, 1.0, "hash"))
        every { anime.isInitialized } returns MutableStateFlow(true)
        every { anime.installedExtensionsFlow } returns MutableStateFlow(emptyList())
        every { anime.availableExtensionsFlow } returns MutableStateFlow(listOf(animePackage(3), animePackage(2)))
        every { anime.untrustedExtensionsFlow } returns MutableStateFlow(emptyList())

        val result = resolver.await()
        result.installable.map { it.pkgName } shouldBe listOf("split", "anime")
        result.installable.map { it.versionCode } shouldBe listOf(3L, 3L)
        result.installable.first().matchedSourceIds shouldBe setOf(1L, 2L)
        result.installable.first().matchedSourceNames shouldBe listOf("Source 1", "Source 2")
        result.installable.last().mediaType shouldBe MediaType.ANIME
        result.untrusted.single() shouldBe UntrustedMissingExtension(MediaType.MANGA, "blocked", "Blocked", 1, "hash")
        result.unavailable.single() shouldBe UnavailableMissingSource(MediaType.MANGA, 5, "From backup")
    }
}

internal fun mangaPackage(pkg: String, version: Long, vararg ids: Long) = Extension.Available(
    pkg, pkg, "1", version, 1.0, "en", false, "hash", "Store",
    ids.map { Extension.Available.Source(it, "en", "Source $it", "") }, "", "", mockk(),
)

internal fun animePackage(version: Long) = AnimeExtension.Available(
    "Anime", "anime", "1", version, 1.0, "en", false, false,
    listOf(AnimeExtension.Available.AnimeSource(4L, "en", "Anime", "")), "", "", mockk(),
)
// KMK <--
