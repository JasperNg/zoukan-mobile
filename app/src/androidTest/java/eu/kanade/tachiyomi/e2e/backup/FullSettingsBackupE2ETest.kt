package eu.kanade.tachiyomi.e2e.backup

import android.net.Uri
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import cafe.adriel.voyager.navigator.Navigator
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.more.settings.screen.data.CreateBackupScreen
import eu.kanade.presentation.more.settings.screen.data.RestoreBackupScreen
import eu.kanade.presentation.theme.TachiyomiTheme
import eu.kanade.tachiyomi.anime.preferences.AnimeLibraryPreferences
import eu.kanade.tachiyomi.data.backup.BackupCodec
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.create.BackupScope
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import eu.kanade.tachiyomi.source.sourcePreferences
import eu.kanade.tachiyomi.ui.player.settings.AudioPreferences
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.domain.storage.service.StoragePreferences
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.zip.GZIPOutputStream
import eu.kanade.tachiyomi.animesource.utils.sourcePreferences as animeSourcePreferences

@RunWith(AndroidJUnit4::class)
class FullSettingsBackupE2ETest : BackupDeviceFixture() {
    @get:Rule
    val ui = createComposeRule()

    private val store = Injekt.get<PreferenceStore>()
    private val mangaSource = AndroidPreferenceStore(app, sourcePreferences("source_$MANGA_SOURCE"))
    private val animeSource = AndroidPreferenceStore(app, animeSourcePreferences(ANIME_SOURCE))
    private val storage = Injekt.get<StoragePreferences>().baseStorageDirectory
    private val undo = mutableListOf<() -> Unit>()

    private fun <T> Preference<T>.save(value: T) {
        val present = isSet()
        val original = get()
        undo += { if (present) set(original) else delete() }
        set(value)
    }

    @After
    fun restoreSettings() {
        undo.asReversed().forEach { it() }
    }

    private fun seedSettings() {
        Injekt.get<UiPreferences>().themeDarkAmoled.save(true)
        Injekt.get<LibraryPreferences>().portraitColumns.save(4)
        Injekt.get<AnimeLibraryPreferences>().portraitColumns().save(5)
        Injekt.get<PlayerPreferences>().progressPreference().save(0.75f)
        Injekt.get<AudioPreferences>().audioDelay().save(125)
        mangaSource.getString("quality").save("original")
        animeSource.getString("quality").save("1080p")
    }

    private fun modifySettings() {
        Injekt.get<UiPreferences>().themeDarkAmoled.set(false)
        Injekt.get<LibraryPreferences>().portraitColumns.set(2)
        Injekt.get<AnimeLibraryPreferences>().portraitColumns().set(3)
        Injekt.get<PlayerPreferences>().progressPreference().set(0.9f)
        Injekt.get<AudioPreferences>().audioDelay().set(0)
        mangaSource.getString("quality").set("compressed")
        animeSource.getString("quality").set("480p")
    }

    @Test
    fun unifiedRestoresSettingsKeepsAccessibleStorageAndPreservesNewerLibraryEdits() = runBlocking {
        libraries.seedBoth()
        seedSettings()
        val directory = kotlin.io.path.createTempDirectory(app.cacheDir.toPath(), "backup-storage-").toFile()
        undo += { directory.deleteRecursively() }
        val local = Uri.fromFile(directory).toString()
        storage.save(local)
        assertTrue(StorageManager.directoryAccessible(app, local))
        val file = createBackup(BackupScope.UNIFIED, BackupOptions())
        val backup = decode(file)
        assertTrue(backup.backupPreferences.any { it.key == storage.key() })
        // Simulate a tree permission that existed only on the exporting device.
        val foreign = backup.copy(
            backupPreferences = backup.backupPreferences.map {
                if (it.key == storage.key()) it.copy(value = StringPreferenceValue("content://missing.invalid/tree/foreign")) else it
            },
        )
        GZIPOutputStream(file.outputStream()).use { it.write(BackupCodec().encode(foreign, BackupScope.UNIFIED)) }
        modifySettings()
        val mangaId = manga.mangasQueries.getMangaByUrlAndSource("/manga/a", MANGA_SOURCE).executeAsOne()._id
        val animeId = anime.animesQueries.getAnimeByUrlAndSource("/anime/x", ANIME_SOURCE).executeAsOne()._id
        libraries.mangaStore.updateEntry(mangaId, notes = "Later manga note")
        libraries.animeStore.updateEntry(animeId, notes = "Later anime note")

        restore(file, RestoreScope.UNIFIED, RestoreOptions())

        assertTrue(Injekt.get<UiPreferences>().themeDarkAmoled.get())
        assertEquals(4, Injekt.get<LibraryPreferences>().portraitColumns.get())
        assertEquals(5, Injekt.get<AnimeLibraryPreferences>().portraitColumns().get())
        assertEquals(0.75f, Injekt.get<PlayerPreferences>().progressPreference().get(), 0f)
        assertEquals(125, Injekt.get<AudioPreferences>().audioDelay().get())
        assertEquals("original", mangaSource.getString("quality").get())
        assertEquals("1080p", animeSource.getString("quality").get())
        assertEquals(local, storage.get())
        assertTrue(StorageManager.directoryAccessible(app, storage.get()))
        assertEquals("Later manga note", manga.mangasQueries.getMangaById(mangaId).executeAsOne().notes)
        assertEquals("Later anime note", anime.animesQueries.getAnimeById(animeId).executeAsOne().notes)
    }

    @Test
    fun mangaOnlyScreensAndOperationsExcludeSettings() = checkScope(BackupScope.MANGA_ONLY)

    @Test
    fun animeOnlyScreensAndOperationsExcludeSettings() = checkScope(BackupScope.ANIME_ONLY)

    @Test
    fun unifiedScreensOfferSettings() = checkScope(BackupScope.UNIFIED)

    private fun checkScope(scope: BackupScope) {
        libraries.seedBoth()
        seedSettings()
        val unified = scope == BackupScope.UNIFIED
        val restoreScope = RestoreScope.valueOf(scope.name)
        val file = runBlocking { createBackup(BackupScope.UNIFIED, BackupOptions()) }
        val full = decode(file)
        val token = BackupPreference("__PRIVATE_pref_mangasync_password_1", StringPreferenceValue("synthetic"))
        val mixed = full.copy(backupPreferences = full.backupPreferences + token)
        GZIPOutputStream(file.outputStream()).use { it.write(BackupCodec().encode(mixed, BackupScope.UNIFIED)) }
        assertTrue(full.backupPreferences.isNotEmpty())
        assertTrue(full.backupSourcePreferences.size >= 2)
        if (!unified) {
            val single = runBlocking { decode(createBackup(scope, BackupOptions(privateSettings = true))) }
            assertTrue(single.backupPreferences.isEmpty())
            assertTrue(single.backupSourcePreferences.isEmpty())
            modifySettings()
            val stores = listOf(store, mangaSource, animeSource)
            val before = stores.map { it.getAll() }
            runBlocking { restore(file, restoreScope, RestoreOptions()) }
            assertEquals(before, stores.map { it.getAll() })
        }

        val restoring = mutableStateOf(false)
        ui.setContent {
            TachiyomiTheme {
                key(restoring.value) {
                    if (restoring.value) {
                        Navigator(RestoreBackupScreen(Uri.fromFile(file).toString(), restoreScope))
                    } else {
                        Navigator(CreateBackupScreen(scope))
                    }
                }
            }
        }
        // Scroll the whole settings card into composition before asserting absence.
        val stores = hasText(app.stringResource(MR.strings.extensionStores))
        ui.onNode(hasScrollToIndexAction()).performScrollToNode(stores)
        ui.onNode(stores).assertIsDisplayed()
        val tokens = hasText(app.stringResource(KMR.strings.backup_tracker_tokens))
        assertEquals(if (unified) 0 else 1, ui.onAllNodes(tokens).fetchSemanticsNodes().size)
        val labels = listOf(MR.strings.app_settings, MR.strings.source_settings)
        (labels + MR.strings.private_settings).forEach {
            assertEquals(if (unified) 1 else 0, ui.onAllNodes(hasText(app.stringResource(it))).fetchSemanticsNodes().size)
        }
        ui.runOnIdle { restoring.value = true }
        val ready = hasText(app.stringResource(KMR.strings.backup_restore_merge_info))
        ui.waitUntil("restore validation", 20_000) { ui.onAllNodes(ready).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(if (unified) 0 else 1, ui.onAllNodes(tokens).fetchSemanticsNodes().size)
        labels.forEach {
            assertEquals(if (unified) 1 else 0, ui.onAllNodes(hasText(app.stringResource(it))).fetchSemanticsNodes().size)
        }
    }
}
