// KMK -->
package eu.kanade.tachiyomi.e2e.installer

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performClick
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import cafe.adriel.voyager.navigator.Navigator
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.extension.interactor.GetMissingLibraryExtensions
import eu.kanade.domain.extension.interactor.InstallMissingExtensions
import eu.kanade.domain.extension.interactor.MissingInstallSummary
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.presentation.more.settings.screen.data.RestoreBackupScreen
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import eu.kanade.tachiyomi.data.backup.BackupCodec
import eu.kanade.tachiyomi.data.backup.BackupNotifier
import eu.kanade.tachiyomi.data.backup.create.BackupScope
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupEpisode
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.backupExtensionStoreMapper
import eu.kanade.tachiyomi.data.backup.restore.BackupRestorer
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.e2e.backup.BackupTestLibraries
import eu.kanade.tachiyomi.e2e.features.FeatureE2ETest
import eu.kanade.tachiyomi.e2e.stores.ANIMEPAHE_PACKAGE
import eu.kanade.tachiyomi.e2e.stores.ANIMEPAHE_SOURCE
import eu.kanade.tachiyomi.e2e.stores.MANGAFIRE_PACKAGE
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.installer.ShizukuStatus
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.util.system.cancelNotification
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mihon.data.extension.anime.service.AnimeExtensionStoreService
import mihon.data.extension.service.ExtensionStoreService
import mihon.domain.extension.anime.interactor.GetAnimeExtensionStores
import mihon.domain.extension.interactor.GetExtensionStores
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.io.File

@RunWith(AndroidJUnit4::class)
internal class MissingExtensionsE2ETest : FeatureE2ETest() {
    private val manga by injectLazy<ExtensionManager>()
    private val anime by injectLazy<AnimeExtensionManager>()
    private val mangaStores by injectLazy<GetExtensionStores>()
    private val animeStores by injectLazy<GetAnimeExtensionStores>()
    private val installer by injectLazy<InstallMissingExtensions>()
    private val resolver by injectLazy<GetMissingLibraryExtensions>()
    private lateinit var libraries: BackupTestLibraries
    private val archive by lazy { File(context.cacheDir, "missing-$unique.tachibk") }

    @Test
    fun restoredStoresResolveAndInstallBothLibraries() {
        tag("nav_library")
        runBlocking {
            assertEmptyStores()
            withTimeout(30_000) { anime.isInitialized.first { it } }
            check(manga.currentInstalled().none { it.pkgName == MANGAFIRE_PACKAGE })
            check(anime.installedExtensionsFlow.value.none { it.pkgName == ANIMEPAHE_PACKAGE })
            check(!File(context.filesDir, "exts/$MANGAFIRE_PACKAGE.ext").exists())
            check(!File(context.filesDir, "anime-exts/$ANIMEPAHE_PACKAGE.ext").exists())
            check(Injekt.get<tachiyomi.domain.manga.interactor.GetFavorites>().await().isEmpty())
            check(Injekt.get<tachiyomi.anime.domain.manga.interactor.GetFavorites>().await().isEmpty())
            libraries = BackupTestLibraries(context)
            remember(Injekt.get<SourcePreferences>().enabledLanguages)
            remember(Injekt.get<SourcePreferences>().extensionUpdatesCount)
            remember(Injekt.get<AnimeSourcePreferences>().enabledLanguages())
            remember(Injekt.get<AnimeSourcePreferences>().animeExtensionUpdatesCount())
            setForTest(Injekt.get<BasePreferences>().extensionInstaller, BasePreferences.ExtensionInstaller.PRIVATE)
            assertTrue(ShizukuStatus.isReady({ true }, { 0 }))
            // Fetch metadata without registering a store. Only the restore can populate SQLDelight.
            val books = Injekt.get<ExtensionStoreService>().fetch(KEIYOUSHI).getOrThrow()
            val shows = Injekt.get<AnimeExtensionStoreService>().fetch(YUZONO).getOrThrow()
            val backup = Backup(
                backupManga = listOf(
                    BackupManga(
                        FIRE,
                        "/fire-$unique",
                        "Book",
                        customTitle = "Local book",
                        chapters = listOf(BackupChapter("/one", "One", lastPageRead = 5)),
                    ),
                ),
                backupAnime = listOf(
                    BackupAnime(
                        ANIMEPAHE_SOURCE,
                        "/pahe-$unique",
                        "Show",
                        customTitle = "Local show",
                        episodes = listOf(BackupEpisode("/one", "One", lastSecondSeen = 50)),
                    ),
                ),
                backupExtensionStores = listOf(backupExtensionStoreMapper(books)),
                backupAnimeExtensionStores = listOf(
                    BackupExtensionStore(
                        shows.indexUrl,
                        shows.name,
                        shows.badgeLabel,
                        shows.signingKey,
                        shows.contact.website,
                        shows.contact.discord,
                        shows.isLegacy,
                        shows.extensionListUrl,
                    ),
                ),
            )
            archive.writeBytes(BackupCodec().encode(backup, BackupScope.UNIFIED))
            assertEmptyStores()
            restore(RestoreScope.UNIFIED, install = false)
            assertEquals(books.signingKey, mangaStores.get().single().signingKey)
            assertEquals(shows.signingKey, animeStores.get().single().signingKey)
            assertEquals(1L, libraries.manga.extension_storeQueries.getCount().executeAsOne())
            assertEquals(1L, libraries.anime.anime_extension_storeQueries.getCount().executeAsOne())
            // Later restores deliberately disagree with local progress, custom titles and both keys.
            val conflicting = backup.copy(
                backupManga = listOf(
                    BackupManga(
                        FIRE,
                        "/fire-$unique",
                        "Remote book",
                        customTitle = "Remote",
                        chapters = listOf(BackupChapter("/one", "One", lastPageRead = 25)),
                    ),
                ),
                backupAnime = listOf(
                    BackupAnime(
                        ANIMEPAHE_SOURCE,
                        "/pahe-$unique",
                        "Remote show",
                        customTitle = "Remote",
                        episodes = listOf(BackupEpisode("/one", "One", lastSecondSeen = 500)),
                    ),
                ),
                backupExtensionStores = backup.backupExtensionStores.map { it.copy(signingKey = "conflict") },
                backupAnimeExtensionStores = backup.backupAnimeExtensionStores.map { it.copy(signingKey = "conflict") },
            )
            archive.writeBytes(BackupCodec().encode(conflicting, BackupScope.UNIFIED))
            installer.refresh(RestoreScope.UNIFIED, updateMetadata = false)
            val result = resolver.await()
            assertEquals(result.toString(), setOf(MANGAFIRE_PACKAGE, ANIMEPAHE_PACKAGE), result.installable.map { it.pkgName }.toSet())
            assertEquals(setOf(FIRE, ANIMEPAHE_SOURCE), result.installable.flatMap { it.matchedSourceIds }.toSet())
            libraries.trackSources(manga.currentAvailable().single { it.pkgName == MANGAFIRE_PACKAGE }.sources.map { it.id })
            libraries.trackSources(anime.availableExtensionsFlow.value.single { it.pkgName == ANIMEPAHE_PACKAGE }.sources.map { it.id })
        }

        select("nav_browse")
        select("browse_manga_extensions")
        review("missing_extensions_banner", "MangaFire")
        select("browse_anime")
        select("browse_anime_extensions")
        review("missing_anime_extensions_banner", "AnimePahe")
        select("nav_library")
        val field = MainActivity::class.java.getDeclaredField("navigator").apply { isAccessible = true }
        val activity = compose.activity
        for (scope in RestoreScope.entries) {
            compose.runOnUiThread { (field.get(activity) as Navigator).push(RestoreBackupScreen(archive.toUri().toString(), scope)) }
            text(KMR.strings.restore_install_missing_extensions)
            up()
            tag("nav_library")
        }
        runBlocking {
            val mangaBefore = libraries.mangaState()
            val animeBefore = libraries.animeState()
            restore(RestoreScope.MANGA_ONLY, install = true)
            awaitInstalled(mangaExpected = true, animeExpected = false)
            restore(RestoreScope.ANIME_ONLY, install = true)
            awaitInstalled(mangaExpected = true, animeExpected = true)
            removePackages()
            restore(RestoreScope.UNIFIED, install = true)
            awaitInstalled(mangaExpected = true, animeExpected = true)
            assertEquals(0, resolver.await().actionableCount)
            assertEquals(mangaBefore.copy(sources = emptyMap<Long, Any>()), libraries.mangaState().copy(sources = emptyMap<Long, Any>()))
            assertEquals(animeBefore.copy(sources = emptyMap<Long, Any>()), libraries.animeState().copy(sources = emptyMap<Long, Any>()))
        }
    }

    private fun review(banner: String, name: String) {
        tag(banner).performClick()
        checkDialog(name)
        node(hasContentDescription(label(MR.strings.action_menu_overflow_description))).performClick()
        text(KMR.strings.missing_extensions_title).performClick()
        checkDialog(name)
    }

    private fun checkDialog(name: String) {
        tag("missing_extensions_dialog")
        node(hasAnyAncestor(isDialog()) and hasText(name, substring = true)).assertIsDisplayed()
        text(MR.strings.action_close).performClick()
        gone(hasTestTag("missing_extensions_dialog"))
    }

    private suspend fun restore(scope: RestoreScope, install: Boolean) {
        var summary: MissingInstallSummary? = null
        withTimeout(120_000) {
            BackupRestorer(context, BackupNotifier(context), false) {
                summary = installer.afterRestore(it)
                null
            }.restore(archive.toUri(), RestoreOptions(installMissingExtensions = install), scope)
        }
        val count = if (scope == RestoreScope.UNIFIED) 2 else 1
        assertEquals(installer.progress.value.toString(), if (install) MissingInstallSummary(count, 0) else null, summary)
    }

    private suspend fun assertEmptyStores() {
        assertTrue(mangaStores.get().isEmpty())
        assertTrue(animeStores.get().isEmpty())
    }

    private suspend fun awaitInstalled(mangaExpected: Boolean, animeExpected: Boolean) {
        withTimeout(20_000) {
            manga.installedExtensionsFlow.first { list -> list.any { it.pkgName == MANGAFIRE_PACKAGE } == mangaExpected }
            anime.installedExtensionsFlow.first { list -> list.any { it.pkgName == ANIMEPAHE_PACKAGE } == animeExpected }
        }
    }

    private suspend fun removePackages() {
        manga.currentInstalled().find { it.pkgName == MANGAFIRE_PACKAGE && !it.isShared }?.let(manga::uninstallExtension)
        anime.installedExtensionsFlow.value.find { it.pkgName == ANIMEPAHE_PACKAGE && !it.isShared }?.let(anime::uninstallExtension)
        awaitInstalled(mangaExpected = false, animeExpected = false)
    }

    @After
    fun cleanup() {
        if (!::libraries.isInitialized) return
        try {
            runBlocking { removePackages() }
        } finally {
            archive.delete()
            context.cancelNotification(Notifications.ID_RESTORE_COMPLETE)
            context.cancelNotification(Notifications.ID_RESTORE_PROGRESS)
            libraries.close()
            runBlocking {
                assertEmptyStores()
                manga.findAvailableExtensions()
                anime.findAvailableExtensions()
            }
        }
    }

    private companion object {
        const val FIRE = 6084907896154116083L
        const val KEIYOUSHI = "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.pb"
        const val YUZONO = "https://raw.githubusercontent.com/yuzono/anime-repo/repo/index.min.json"
    }
}
// KMK <--
