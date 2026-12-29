@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package eu.kanade.tachiyomi.e2e.features

import android.content.Context
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.kanade.domain.anime.track.AnimeTrackSync
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.domain.track.interactor.RefreshTracks
import eu.kanade.domain.track.interactor.SyncChapterProgressWithTrack
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.anime.data.track.AnimeTrackApi
import eu.kanade.tachiyomi.anime.preferences.AnimePreferenceStore
import eu.kanade.tachiyomi.anime.preferences.AnimePreferences
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.sync.SyncManager
import eu.kanade.tachiyomi.data.sync.SyncNotifier
import eu.kanade.tachiyomi.data.sync.service.SyncData
import eu.kanade.tachiyomi.data.sync.service.SyncYomiSyncService
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.anilist.dto.ALOAuth
import eu.kanade.tachiyomi.data.track.bangumi.dto.BGMOAuth
import eu.kanade.tachiyomi.data.track.kitsu.dto.KitsuOAuth
import eu.kanade.tachiyomi.data.track.myanimelist.dto.MALOAuth
import eu.kanade.tachiyomi.data.track.shikimori.dto.SMOAuth
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.ui.home.HomeScreen
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.protobuf.ProtoBuf
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.chapter.interactor.UpdateChapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.repository.TrackRepository
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektRegistrar
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.get
import java.io.ByteArrayOutputStream
import java.lang.reflect.Type
import java.util.zip.GZIPOutputStream
import tachiyomi.anime.domain.track.model.Track as AnimeTrack
import tachiyomi.anime.domain.track.repository.TrackRepository as AnimeTrackRepository

@RunWith(AndroidJUnit4::class)
internal class SpoofedLoginTrackersAndSyncE2ETest : LocalMediaE2ETest() {
    private val server = FeatureHttpServer()
    private val original = Injekt
    private val testFile = "e2e-accounts-$unique"
    private lateinit var store: AndroidPreferenceStore

    @Before
    fun startServer() {
        store = AndroidPreferenceStore(context, context.getSharedPreferences(testFile, Context.MODE_PRIVATE))
        server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
    }

    @After
    fun removeAccountsAndStopServer() {
        Injekt = original
        try {
            server.stop()
            server.assertHealthy()
        } finally {
            // Flush outstanding apply() writes before removing the isolated file, including private keys.
            val file = context.getSharedPreferences(testFile, Context.MODE_PRIVATE)
            check(file.edit().clear().commit())
            check(context.deleteSharedPreferences(testFile))
        }
    }

    @Test
    fun trackingSettingsShowLoggedInAccountsAndSimklUsesItsAnimeToken() {
        val manager = signIn()
        openSettings()
        scrollTo(hasText(label(MR.strings.pref_category_tracking))).performClick()
        for (tracker in manager.loggedInTrackers()) {
            val row = hasText(tracker.name)
            scrollTo(row)
            node(row and hasContentDescription(label(MR.strings.login_success))).assertIsDisplayed()
        }

        // Simkl has no TrackerManager entry or Settings row. Its anime bridge reads a private token directly.
        val sync = Injekt.get<AnimeTrackSync>()
        assertTrue(sync.isLoggedIn(AnimeTrackApi.SIMKL))
        simklToken().delete()
        assertFalse(sync.isLoggedIn(AnimeTrackApi.SIMKL))
        assertFalse(sync.isLoggedIn(manager.mangaUpdates.id))
        assertTrue(server.calls.isEmpty())
    }

    @Test
    fun mangaTrackingSheetPullsChapterProgressAndPushesNewReadsToSixServices() {
        useLocalStorage()
        val book = runBlocking { seedBook() }
        val manager = signIn()
        val endpoints = mockTrackers(anime = false)
        val repository = Injekt.get<TrackRepository>()
        val id = book.manga.id
        val links = manager.loggedInTrackers().map { tracker ->
            Track(
                id = 0L,
                mangaId = id,
                trackerId = tracker.id,
                remoteId = 42L,
                libraryId = 84L,
                title = "Manga #${tracker.id}",
                lastChapterRead = 0.0,
                totalChapters = 12L,
                status = tracker.getReadingStatus(),
                score = 0.0,
                remoteUrl = "${server.url}/manga/42",
                startDate = 0L,
                finishDate = 0L,
                private = false,
            )
        }
        runBlocking { repository.insertAll(links) }
        openDetail(HomeScreen.Tab.MangaLib(id))
        val tracking = context.pluralStringResource(MR.plurals.num_trackers, links.size, links.size)
        node(hasText(tracking)).performClick()
        // Opening the sheet performs RefreshTracks against the authenticated service APIs.
        // Pump the sheet's composition while its model starts. A semantics query here can block
        // on Espresso idleness while the dialog is resizing for the six incoming tracker rows.
        await("the tracking sheet to contact every linked service") {
            compose.mainClock.advanceTimeByFrame()
            server.assertHealthy()
            server.calls.mapNotNull { it.headers["x-tracker-host"] }.toSet().size == links.size
        }
        node(hasText(links.first().title)).performScrollTo().assertIsDisplayed()
        await("all manga trackers to refresh") {
            server.assertHealthy()
            val rows = repository.getTracksByMangaId(id)
            rows.size == links.size && rows.all { it.lastChapterRead == 1.0 }
        }
        for (link in links) node(hasText(link.title)).performScrollTo().assertIsDisplayed()

        runBlocking {
            withTimeout(30_000) {
                val bridge = Injekt.get<SyncChapterProgressWithTrack>()
                val remote = repository.getTracksByMangaId(id)
                val first = remote.single { it.trackerId == manager.myAnimeList.id }
                assertEquals(1, bridge.sync(id, first, manager.myAnimeList))
                val chapter = Injekt.get<GetChapter>()
                assertTrue(checkNotNull(chapter.await(book.chapters.first().id)).read)
                val next = book.chapters.last().id
                assertFalse(checkNotNull(chapter.await(next)).read)
                Injekt.get<UpdateChapter>().await(ChapterUpdate(next, read = true))
                for (track in remote) {
                    bridge.sync(id, track, checkNotNull(manager.get(track.trackerId)))
                }
            }
        }
        server.assertHealthy()
        assertEquals(links.associate { it.trackerId to 2 }, endpoints.updates)
        val rows = runBlocking { repository.getTracksByMangaId(id) }
        assertEquals(links.associate { it.trackerId to 2.0 }, rows.associate { it.trackerId to it.lastChapterRead })
    }

    @Test
    fun animeTrackingSheetPullsProgressAndBridgePushesNewEpisodesIncludingSimkl() {
        useLocalStorage()
        val series = runBlocking { seedSeries() }
        val manager = signIn()
        val endpoints = mockTrackers(anime = true)
        val repository = Injekt.get<AnimeTrackRepository>()
        val sync = Injekt.get<AnimeTrackSync>()
        val id = series.season.id
        val ids = (1L..5L).toList() + AnimeTrackApi.SIMKL
        val links = ids.map { tracker ->
            assertTrue(sync.isLoggedIn(tracker))
            AnimeTrack(
                id = 0L,
                mangaId = id,
                trackerId = tracker,
                remoteId = 42L,
                libraryId = null,
                title = "Anime #$tracker",
                lastChapterRead = 0.0,
                totalChapters = 12L,
                status = manager.get(tracker)?.getReadingStatus() ?: 1L,
                score = 0.0,
                remoteUrl = "${server.url}/anime/42",
                startDate = 0L,
                finishDate = 0L,
                private = false,
            )
        }
        runBlocking { repository.insertAll(links) }
        openDetail(HomeScreen.Tab.AnimeLib(id))
        tag("anime.detail.tracking").performClick()
        tag("anime.tracking.sync").performClick()
        visibleText(label(KMR.strings.update_completed))
        server.assertHealthy()
        val pulled = runBlocking { repository.getTracksByMangaId(id) }
        // Simkl only accepts outbound history. The five catalogue services return progress and score.
        assertEquals(ids.toSet(), pulled.map { it.trackerId }.toSet())
        val list = hasScrollToIndexAction() and hasAnyAncestor(hasTestTag("anime.tracking"))
        for (track in pulled) {
            val progress = if (track.trackerId == AnimeTrackApi.SIMKL) 0 else 1
            assertEquals(progress.toDouble(), track.lastEpisodeSeen, 0.0)
            if (progress == 1) assertEquals(7.0, track.score, 0.0)
            scrollTo(hasTestTag("anime.tracking.account.${track.trackerId}"), list)
                .assert(hasText(track.title))
                .assert(hasText("$progress / 12", substring = true))
        }
        assertTrue(endpoints.updates.isEmpty())

        runBlocking {
            withTimeout(30_000) {
                assertEquals(emptyList<Long>(), sync.trackEpisode(series.episodes.last()))
                server.assertHealthy()
                assertEquals(ids.associateWith { 2 }, endpoints.updates)
                val saved = repository.getTracksByMangaId(id)
                assertEquals(ids.associateWith { 2.0 }, saved.associate { it.trackerId to it.lastEpisodeSeen })
                val requests = server.calls.size
                assertEquals(emptyList<Long>(), sync.trackEpisode(series.episodes.first()))
                assertEquals("An older episode must not regress progress", requests, server.calls.size)
            }
        }
    }

    @Test
    fun syncYomiAuthenticatesMergesGzippedBackupAndUploadsWithEtag() {
        val key = "e2e-sync-$unique"
        val preferences = SyncPreferences(store).apply {
            clientHost.set(server.url)
            clientAPIKey.set(key)
            syncService.set(SyncManager.SyncService.SYNCYOMI.value)
            lastSyncEtag.set("\"previous\"")
        }
        val proto = Injekt.get<ProtoBuf>()
        val remote = Backup(
            backupManga = listOf(
                BackupManga(1L, "/remote", title = "Remote"),
                BackupManga(1L, "/shared", title = "Newer", version = 2),
            ),
        )
        val local = Backup(
            backupManga = listOf(
                BackupManga(1L, "/local", title = "Local"),
                BackupManga(1L, "/shared", title = "Older", version = 1),
            ),
        )
        val expected = mapOf("/local" to "Local", "/remote" to "Remote", "/shared" to "Newer")
        fun verifyMerged(backup: Backup) {
            assertEquals(expected.size, backup.backupManga.size)
            assertEquals(expected, backup.backupManga.associate { it.url to it.title })
        }

        server.respond = { call ->
            assertEquals(key, call.headers["x-api-token"])
            when (call.route) {
                "POST /api/sync/event" -> server.json("{}")
                "GET /api/sync/content" -> {
                    assertEquals("\"previous\"", call.headers["if-none-match"])
                    gzipReply(proto.encodeToByteArray(Backup.serializer(), remote), "\"remote\"")
                }
                "PUT /api/sync/content" -> {
                    assertEquals("\"remote\"", call.headers["if-match"])
                    assertEquals("application/octet-stream", call.headers["content-type"])
                    // SyncYomi sends a raw protobuf on PUT. OkHttp transparently inflates the GET response.
                    verifyMerged(proto.decodeFromByteArray(Backup.serializer(), call.bytes))
                    gzipReply(call.bytes, "\"uploaded\"")
                }
                else -> error("Unexpected SyncYomi request ${call.route}")
            }
        }

        val service = SyncYomiSyncService(context, Injekt.get(), preferences, SyncNotifier(context))
        val merged = runBlocking { withTimeout(20_000) { service.doSync(SyncData(backup = local)) } }
        server.assertHealthy()
        verifyMerged(checkNotNull(merged))
        assertEquals("\"uploaded\"", preferences.lastSyncEtag.get())
        assertEquals(
            listOf("POST /api/sync/event", "GET /api/sync/content", "PUT /api/sync/content", "POST /api/sync/event"),
            server.calls.map { it.route },
        )
        assertEquals("SYNC_STARTED", JSONObject(server.calls.first().body).getString("event"))
        assertEquals("SYNC_SUCCESS", JSONObject(server.calls.last().body).getString("event"))
    }

    private fun gzipReply(data: ByteArray, etag: String): NanoHTTPD.Response {
        val buffer = ByteArrayOutputStream()
        GZIPOutputStream(buffer).use { it.write(data) }
        val compressed = buffer.toByteArray()
        return NanoHTTPD.newFixedLengthResponse(
            NanoHTTPD.Response.Status.OK,
            "application/octet-stream",
            compressed.inputStream(),
            compressed.size.toLong(),
        ).apply {
            addHeader("Content-Encoding", "gzip")
            addHeader("ETag", etag)
        }
    }

    private fun mockTrackers(anime: Boolean): TrackerEndpoints {
        val endpoints = TrackerEndpoints(anime, ::token)
        server.respond = { server.json(endpoints.reply(it)) }
        return endpoints
    }

    private fun token(id: Long) = "e2e-$unique-$id"

    private fun simklToken() =
        store.getString(Preference.privateKey("pref_mangasync_password_${AnimeTrackApi.SIMKL}"))

    private fun signIn(): TrackerManager {
        val network = server.trackerNetwork(context)
        val preferences = TrackPreferences(store).apply {
            autoSyncProgressFromTrackers.set(false)
            autoUpdateTrack.set(true)
        }
        // Only bind the network on the thread creating these trackers. Resolve their lazy dependencies
        // here so neither existing production clients nor unrelated background services use this server.
        val manager = try {
            Injekt = scope(
                mapOf(NetworkHelper::class.java to network, TrackPreferences::class.java to preferences),
                Thread.currentThread(),
            )
            TrackerManager().also { fresh ->
                for (tracker in fresh.trackers.filterIsInstance<BaseTracker>()) {
                    check(tracker.trackPreferences === preferences && tracker.client === network.client)
                }
            }
        } finally {
            Injekt = original
        }
        val ids = setOf(1L, 2L, 3L, 4L, 5L, 7L)
        for (tracker in manager.getAll(ids)) {
            // Kitsu stores its numeric user ID in the password slot, MangaUpdates stores a session.
            if (tracker == manager.kitsu) {
                preferences.setCredentials(tracker, "reader@example.invalid", "1234")
            } else {
                preferences.setCredentials(tracker, "1234", token(tracker.id))
            }
        }
        val now = System.currentTimeMillis() / 1000
        val ttl = 86_400L
        manager.myAnimeList.saveOAuth(MALOAuth("Bearer", "refresh", token(1), ttl))
        manager.aniList.saveOAuth(ALOAuth(token(2), "Bearer", now + ttl, ttl))
        manager.kitsu.saveToken(KitsuOAuth(token(3), "Bearer", now, ttl, "refresh"))
        manager.shikimori.saveToken(SMOAuth(token(4), "Bearer", now, ttl, "refresh"))
        manager.bangumi.saveToken(BGMOAuth(token(5), "Bearer", now, ttl, "refresh", 1234L))
        simklToken().set(token(AnimeTrackApi.SIMKL))
        assertEquals(ids, manager.loggedInTrackers().map { it.id }.toSet())

        val anime = AnimePreferences(AnimePreferenceStore(store))
        val api = AnimeTrackApi(network, store)
        val sync = AnimeTrackSync(manager, Injekt.get(), api, anime, preferences)
        val refresh = RefreshTracks(Injekt.get(), manager, Injekt.get(), Injekt.get())
        Injekt = scope(
            mapOf(
                TrackerManager::class.java to manager,
                TrackPreferences::class.java to preferences,
                RefreshTracks::class.java to refresh,
                AnimePreferences::class.java to anime,
                AnimeTrackApi::class.java to api,
                AnimeTrackSync::class.java to sync,
            ),
        )
        return manager
    }

    private fun scope(bindings: Map<Class<*>, Any>, onlyThread: Thread? = null) = InjektScope(
        object : InjektRegistrar by original {
            @Suppress("UNCHECKED_CAST")
            override fun <R : Any> getInstance(forType: Type): R {
                if (onlyThread == null || onlyThread == Thread.currentThread()) {
                    bindings[forType]?.let { return it as R }
                }
                return original.getInstance(forType)
            }
        },
    )
}
