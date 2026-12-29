package eu.kanade.tachiyomi.e2e.workmanager

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.performClick
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.cash.sqldelight.db.SqlDriver
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.anime.data.library.AnimeLibraryUpdateJob
import eu.kanade.tachiyomi.anime.di.AnimeDatabaseDriver
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionUpdateJob
import eu.kanade.tachiyomi.anime.preferences.AnimeDownloadPreferences
import eu.kanade.tachiyomi.anime.preferences.AnimeLibraryPreferences
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import eu.kanade.tachiyomi.data.BackupRestoreStatus
import eu.kanade.tachiyomi.data.LibraryUpdateStatus
import eu.kanade.tachiyomi.data.backup.BackupCodec
import eu.kanade.tachiyomi.data.backup.create.BackupCreateJob
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.create.BackupScope
import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.restore.BackupRestoreJob
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import eu.kanade.tachiyomi.data.backup.restore.merge.EntryKey
import eu.kanade.tachiyomi.data.backup.restore.merge.Progress
import eu.kanade.tachiyomi.data.library.LibraryUpdateJob
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.e2e.backup.ANIME_SOURCE
import eu.kanade.tachiyomi.e2e.backup.BackupTestLibraries
import eu.kanade.tachiyomi.e2e.backup.MANGA_SOURCE
import eu.kanade.tachiyomi.extension.api.ExtensionApi
import eu.kanade.tachiyomi.ui.player.AniyomiMPVView
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerViewer
import eu.kanade.tachiyomi.util.system.cancelNotification
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.anime.data.AnimeDatabase
import tachiyomi.anime.domain.chapter.repository.ChapterRepository
import tachiyomi.data.Database
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.util.zip.GZIPInputStream

@RunWith(AndroidJUnit4::class)
internal class WorkManagerAndLifecycleE2ETest : MediaWorkFixture() {
    @Test
    fun libraryUpdateJobRunsAndRecordsErrorsInUi() {
        val db = Injekt.get<Database>()
        val repository = Injekt.get<MangaRepository>()
        val errors = db.libraryUpdateErrorQueries
        val messages = db.libraryUpdateErrorMessageQueries
        val existingMessages = messages.getAllErrorMessages().executeAsList().map { it._id }
        val progress = Injekt.get<LibraryUpdateStatus>().progress
        val original = progress.value
        remember(Injekt.get<LibraryPreferences>().lastUpdatedTimestamp)
        // An unregistered source deterministically throws SourceNotInstalledException in the real update loop.
        val missing = 8_800_000_000_000_000_091L
        assertNull(Injekt.get<SourceManager>().get(missing))
        val row = Manga.create().copy(
            source = missing,
            url = "/missing/$unique",
            ogTitle = "Missing source $unique",
            favorite = true,
            initialized = true,
            dateAdded = System.currentTimeMillis(),
        )
        val manga = runBlocking { repository.insertNetworkManga(listOf(row)).single() }
        afterTest { repository.deleteManga(manga.id) }
        afterTest {
            progress.value = original
            context.cancelNotification(Notifications.ID_LIBRARY_ERROR)
            val id = errors.getAllErrors().executeAsList().find { it.manga_id == manga.id }?.message_id
            errors.deleteMangaErrors(listOf(manga.id))
            if (id != null && id !in existingMessages) removeUnusedMessage(Injekt.get(), id)
        }
        assertTrue(errors.getAllErrors().executeAsList().none { it.manga_id == manga.id })
        runWorker<LibraryUpdateJob>(workDataOf("manga_ids" to longArrayOf(manga.id)))
        val error = errors.getAllErrors().executeAsList().single { it.manga_id == manga.id }
        assertTrue(error.last_update > 0)
        val message = messages.getAllErrorMessages().executeAsList().single { it._id == error.message_id }.message
        assertEquals(label(MR.strings.loader_not_implemented_error), message)

        select("nav_more")
        scrollTo(hasText(label(KMR.strings.option_label_library_update_errors))).performClick()
        gone(hasTestTag("nav_more"))
        visibleText(message)
        visibleText(manga.title)
    }

    @Test
    fun animeLibraryUpdateJobRunsUnderApi35ForegroundRules() {
        useLocalStorage()
        val preferences = Injekt.get<AnimeLibraryPreferences>()
        setForTest(preferences.autoUpdateMetadata(), false)
        setForTest(preferences.lastUpdatedTimestamp(), 0L)
        setForTest(Injekt.get<AnimeDownloadPreferences>().downloadNewChapters(), false)
        val series = runBlocking { seedSeries() }
        val id = series.season.id
        val episodes = Injekt.get<ChapterRepository>()
        val db = Injekt.get<AnimeDatabase>()
        val errors = db.libraryUpdateErrorQueries
        val existingMessages = db.libraryUpdateErrorMessageQueries.getAllErrorMessages().executeAsList().map { it._id }
        afterTest {
            val message = errors.getAllErrors().executeAsList().find { it.anime_id == id }?.message_id
            errors.deleteAnimeErrors(listOf(id))
            if (message != null && message !in existingMessages) {
                removeUnusedMessage(Injekt.get<AnimeDatabaseDriver>().driver, message)
            }
            context.cancelNotification(-1102) // AnimeLibraryUpdateNotifier error and new episode notifications
            context.cancelNotification(-1103)
        }
        // Leave the MP4 in the local source. A worker that just returns success cannot reconstruct this row.
        val removed = series.episodes.last()
        runBlocking {
            episodes.removeChaptersWithIds(listOf(removed.id))
            assertNull(episodes.getChapterByUrlAndMangaId(removed.url, id))
        }
        runWorker<AnimeLibraryUpdateJob>(workDataOf("anime_ids" to longArrayOf(id)))
        assertTrue(preferences.lastUpdatedTimestamp().get() > 0)
        assertTrue(errors.getAllErrors().executeAsList().none { it.anime_id == id })
        val restored = runBlocking { episodes.getChapterByMangaId(id) }
        assertEquals(series.episodes.map { it.url }.sorted(), restored.map { it.url }.sorted())
    }

    // Neither schema has a single-message delete query. Keep pre-existing and shared diagnostics.
    private fun removeUnusedMessage(driver: SqlDriver, messageId: Long) {
        driver.execute(
            null,
            "DELETE FROM libraryUpdateErrorMessage WHERE _id = ? AND NOT EXISTS " +
                "(SELECT 1 FROM libraryUpdateError WHERE message_id = libraryUpdateErrorMessage._id)",
            1,
        ) { bindLong(0, messageId) }
    }

    @Test
    fun backupCreateAndRestoreJobsRunThroughWorkManager() {
        val libraries = BackupTestLibraries(context)
        afterTest { libraries.close() }
        val log = File(context.externalCacheDir, "komikku_restore_error.txt")
        preserveEdits(log)
        if (log.exists()) check(log.delete())
        val progress = Injekt.get<BackupRestoreStatus>().progress
        val initial = progress.value
        afterTest {
            progress.value = initial
            context.cancelNotification(Notifications.ID_BACKUP_COMPLETE)
            context.cancelNotification(Notifications.ID_RESTORE_COMPLETE)
        }
        libraries.seedBoth()
        val manga = libraries.mangaStore
        val anime = libraries.animeStore
        val keepBook = checkNotNull(manga.findEntry(EntryKey(MANGA_SOURCE, "/manga/a"))).id
        val keepShow = checkNotNull(anime.findEntry(EntryKey(ANIME_SOURCE, "/anime/x"))).id
        val book = EntryKey(MANGA_SOURCE, "/manga/$unique")
        val show = EntryKey(ANIME_SOURCE, "/anime/$unique")
        manga.transaction { manga.insertEntry(BackupManga(book.source, book.url, "Book $unique"), book) }
        anime.transaction { anime.insertEntry(BackupAnime(show.source, show.url, "Show $unique"), show) }
        val exports = BackupScope.entries.associateWith { scope -> export(scope, book, show) }

        // Advance both libraries *after* all three snapshots. Restoring must add the missing entries
        // without rolling back notes, bookmarks, read position or watch position on the survivors.
        manga.updateEntry(keepBook, notes = "Edited book")
        anime.updateEntry(keepShow, notes = "Edited show")
        val chapter = Progress(true, true, 12)
        val episode = Progress(true, false, 42, filler = true)
        manga.advanceItem(manga.items(keepBook).getValue("/ch/2").id, chapter)
        anime.advanceItem(anime.items(keepShow).getValue("/ep/2").id, episode)
        val options = RestoreOptions(appSettings = false, sourceSettings = false, extensionStores = false)
        for (scope in RestoreScope.entries) {
            // Also restore the unified archive through both filters. A pre-filtered archive alone
            // cannot detect a restore worker that silently drops its scope argument.
            val inputs = listOf(BackupScope.valueOf(scope.name), BackupScope.UNIFIED).distinct()
            for (input in inputs) {
                manga.findEntry(book)?.let { libraries.removeManga(it.id) }
                anime.findEntry(show)?.let { libraries.removeAnime(it.id) }
                assertNull(manga.findEntry(book))
                assertNull(anime.findEntry(show))
                val beforeManga = libraries.mangaState()
                val beforeAnime = libraries.animeState()
                val uri = exports.getValue(input).toUri().toString()
                runWorker<BackupRestoreJob>(BackupRestoreJob.restoreInput(uri, options, sync = false, scope = scope))
                check(!log.exists()) { log.readText() }
                assertEquals(scope != RestoreScope.ANIME_ONLY, manga.findEntry(book) != null)
                assertEquals(scope != RestoreScope.MANGA_ONLY, anime.findEntry(show) != null)
                if (scope == RestoreScope.MANGA_ONLY) assertEquals(beforeAnime, libraries.animeState())
                if (scope == RestoreScope.ANIME_ONLY) assertEquals(beforeManga, libraries.mangaState())
                assertEquals("Edited book", libraries.manga.mangasQueries.getMangaById(keepBook).executeAsOne().notes)
                assertEquals("Edited show", libraries.anime.animesQueries.getAnimeById(keepShow).executeAsOne().notes)
                assertEquals(chapter, manga.items(keepBook).getValue("/ch/2").progress)
                assertEquals(episode, anime.items(keepShow).getValue("/ep/2").progress)
            }
        }
    }

    private fun export(scope: BackupScope, book: EntryKey, show: EntryKey): File {
        val file = File.createTempFile("worker-$unique-", ".tachibk", context.cacheDir)
        afterTest { check(!file.exists() || file.delete()) }
        val options = BackupOptions(appSettings = false, sourceSettings = false, extensionStores = false)
        // The manual worker attaches the export to a share notification. Give it a grantable URI.
        runWorker<BackupCreateJob>(BackupCreateJob.manualInput(file.contentUri().toString(), options, scope))
        assertTrue(file.length() > 0)
        val unfiltered = GZIPInputStream(file.inputStream()).use { BackupCodec().decode(it.readBytes()) }
        if (scope == BackupScope.ANIME_ONLY) {
            assertTrue(unfiltered.backupManga.isEmpty() && unfiltered.backupCategories.isEmpty())
            assertTrue(unfiltered.backupSources.isEmpty())
        } else {
            assertTrue(unfiltered.backupManga.any { it.source == book.source && it.url == book.url })
        }
        if (scope == BackupScope.MANGA_ONLY) {
            assertTrue(unfiltered.backupAnime.isEmpty() && unfiltered.backupAnimeCategories.isEmpty())
            assertTrue(unfiltered.backupAnimeSources.isEmpty())
        } else {
            assertTrue(unfiltered.backupAnime.any { it.source == show.source && it.url == show.url })
        }
        return file
    }

    @Test
    fun extensionUpdateJobsRunThroughWorkManager() {
        remember(Injekt.get<SourcePreferences>().extensionUpdatesCount)
        val count = Injekt.get<AnimeSourcePreferences>().animeExtensionUpdatesCount()
        remember(count)
        val noAnimeStores = Injekt.get<AnimeDatabase>().anime_extension_storeQueries.getCount().executeAsOne() == 0L
        if (noAnimeStores) count.set(7)
        runWorker<MangaExtensionCheckWorker>(foreground = false)
        runWorker<AnimeExtensionUpdateJob>(foreground = false)
        if (noAnimeStores) assertEquals(0, count.get())
    }

    @Test
    fun mainActivitySurvivesRecreationAndTabStatePersists() {
        val scenario = compose.activityRule.scenario
        select("nav_anime")
        tag("anime.library")
        val first = compose.activity
        scenario.recreate()
        assertNotSame(first, compose.activity)
        assertEquals(Lifecycle.State.RESUMED, scenario.state)
        node(hasTestTag("nav_anime") and isSelected()).assertIsDisplayed()
        tag("anime.library")

        select("nav_browse")
        select("browse_anime")
        val second = compose.activity
        scenario.recreate()
        assertNotSame(second, compose.activity)
        assertEquals(Lifecycle.State.RESUMED, scenario.state)
        node(hasTestTag("nav_browse") and isSelected()).assertIsDisplayed()
        tag("browse_anime").assertIsSelected()
        select("nav_library")
    }

    @Test
    fun readerAndPlayerActivitiesSurviveRecreation() {
        useLocalStorage()
        configureReader()
        val (book, chapters) = runBlocking { seedBook() }
        val id = chapters.first().id
        val readerIntent = ReaderActivity.newIntent(context, book.id, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val reader = ActivityScenario.launch<ReaderActivity>(readerIntent)
        reader.use {
            val before = reader.resumed()
            awaitPage(before, id, 1, 3, downloaded = false, width = 320)
            compose.runOnUiThread { (before.viewModel.state.value.viewer as PagerViewer).moveToNext() }
            awaitPage(before, id, 2, 3, downloaded = false, width = 340)
            reader.recreate()
            val after = reader.resumed()
            assertNotSame(before, after)
            assertTrue(before.isDestroyed)
            awaitPage(after, id, 2, 3, downloaded = false, width = 340)
        }
        assertEquals(Lifecycle.State.DESTROYED, reader.state)

        configurePlayer()
        val file = File.createTempFile("player-$unique-", ".mp4", context.cacheDir)
        afterTest { check(!file.exists() || file.delete()) }
        InstrumentationRegistry.getInstrumentation().context.assets.open("e2e/bars.mp4").use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        val title = "Recreated clip $unique"
        val playerIntent = PlayerActivity.newFileIntent(context, file.contentUri(), title)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val player = ActivityScenario.launch<PlayerActivity>(playerIntent)
        lateinit var current: AniyomiMPVView
        player.use {
            val before = player.resumed()
            val old = awaitVideo(before, title)
            val position = compose.runOnUiThread { checkNotNull(old.mpv?.getPropertyDouble("time-pos")) }
            player.recreate()
            val after = player.resumed()
            assertNotSame(before, after)
            assertTrue(before.isDestroyed)
            assertReleased(old)
            current = awaitVideo(after, title, afterSeconds = position + 0.25)
            assertNotSame(old, current)
        }
        assertEquals(Lifecycle.State.DESTROYED, player.state)
        assertReleased(current)
    }

    private fun File.contentUri() = FileProvider.getUriForFile(context, "${context.packageName}.provider", this)

    private fun <T : Activity> ActivityScenario<T>.resumed(): T {
        assertEquals(Lifecycle.State.RESUMED, state)
        lateinit var result: T
        onActivity {
            assertFalse(it.isFinishing)
            result = it
        }
        return result
    }
}

// Manga update checks live in MainActivity's ExtensionApi call on this branch. There is no production
// manga ExtensionUpdateJob. This test-only adapter gives the exact check a real WorkManager lifecycle.
internal class MangaExtensionCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        ExtensionApi().checkForUpdates(applicationContext)
        return Result.success()
    }
}
