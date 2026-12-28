package eu.kanade.tachiyomi.anime

import eu.kanade.domain.anime.interactor.SetAnimeSeenStatus
import eu.kanade.domain.anime.track.AnimeTrackSync
import eu.kanade.domain.track.model.AutoTrackState
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadManager
import eu.kanade.tachiyomi.anime.data.track.AnimeTrackApi
import eu.kanade.tachiyomi.anime.data.track.progressRequest
import eu.kanade.tachiyomi.anime.data.track.simklProgressRequests
import eu.kanade.tachiyomi.anime.preferences.AnimePreferenceStore
import eu.kanade.tachiyomi.anime.preferences.AnimePreferences
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import okio.Buffer
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.chapter.repository.ChapterRepository
import tachiyomi.anime.domain.download.service.DownloadPreferences
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.episode.model.EpisodeUpdate
import tachiyomi.anime.domain.manga.repository.MangaRepository
import tachiyomi.anime.domain.track.model.Track
import tachiyomi.anime.domain.track.repository.TrackRepository
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import java.io.IOException

class AnimeTrackSyncTest {
    private fun track(id: Long, progress: Double = 4.0) = Track(
        id = id, mangaId = 7, trackerId = id, remoteId = 45, libraryId = 99, title = "Show",
        lastChapterRead = progress, totalChapters = 12, status = 1, score = 9.0,
        remoteUrl = "/anime/45", startDate = 0, finishDate = 0, private = true,
    )

    private fun Request.payload(): String = Buffer().apply { requireNotNull(body).writeTo(this) }.readUtf8()

    private fun Request.json() = Json.parseToJsonElement(payload()).jsonObject

    private fun JsonElement.field(key: String) = jsonObject.getValue(key).jsonPrimitive.content

    @Test
    fun `shared tracker identities map to anime progress requests and preserve unrelated fields`() {
        val mal = progressRequest(track(1), false)
        mal.url.encodedPath shouldBe "/v2/anime/45/my_list_status"
        mal.method shouldBe "PUT"
        mal.payload() shouldBe "status=watching&num_watched_episodes=4"
        val anilist = progressRequest(track(2), true)
        anilist.url.host shouldBe "graphql.anilist.co"
        val variables = anilist.json().getValue("variables")
        variables.field("id") shouldBe "45"
        variables.field("progress") shouldBe "4"
        variables.field("status") shouldBe "COMPLETED"
        val kitsu = progressRequest(track(3), false)
        kitsu.url.encodedPath shouldBe "/api/edge/library-entries/99"
        kitsu.method shouldBe "PATCH"
        kitsu.json().getValue("data").jsonObject.getValue("attributes").field("progress") shouldBe "4"
        val shikimori = progressRequest(track(4), false, "7").json().getValue("user_rate")
        shikimori.field("target_type") shouldBe "Anime"
        shikimori.field("user_id") shouldBe "7"
        shikimori.field("episodes") shouldBe "4"
        val bangumi = progressRequest(track(5), true)
        bangumi.url.encodedPath shouldBe "/v0/users/-/collections/45"
        bangumi.method shouldBe "PATCH"
        bangumi.json().keys shouldBe setOf("type", "ep_status")
        bangumi.json().field("ep_status") shouldBe "4"
        bangumi.json().field("type") shouldBe "2"
    }

    @Test
    fun `Simkl sends only new watch history in bounded batches and treats movies separately`() {
        val series = track(AnimeTrackApi.SIMKL, 211.0)
        val pages = simklProgressRequests(series, false, 10).map { request ->
            request.url.encodedPath shouldBe "/sync/history"
            request.json().getValue("shows").jsonArray.single().jsonObject
                .getValue("seasons").jsonArray.single().jsonObject
                .getValue("episodes").jsonArray.map { it.field("number").toInt() }
        }.toList()
        pages.map { it.size } shouldBe listOf(100, 100, 1)
        pages.flatten() shouldBe (11..211).toList()
        val movie = series.copy(remoteUrl = "https://simkl.com/movies/45")
        simklProgressRequests(movie, true, 0).single().json().keys shouldBe setOf("movies")
    }

    @Test
    fun `failed and logged-out trackers never overwrite local rows or stop other services`() = runTest {
        val linked = mockk<BaseTracker> {
            every { isLoggedIn } returns true
            every { getCompletionStatus() } returns 2L
        }
        val signedOut = mockk<BaseTracker> { every { isLoggedIn } returns false }
        val manager = mockk<TrackerManager> {
            every { get(1L) } returns linked
            every { get(2L) } returns signedOut
            every { get(3L) } returns linked
            every { get(4L) } returns linked
        }
        val repo = mockk<TrackRepository>(relaxUnitFun = true) {
            coEvery { getTracksByMangaId(7) } returns listOf(track(1), track(2), track(3, 12.0), track(4))
        }
        val api = mockk<AnimeTrackApi>(relaxUnitFun = true) {
            coEvery { update(match { it.trackerId == 1L }, linked, true, 4) } throws IOException("offline")
        }
        val store = InMemoryPreferenceStore()
        val prefs = TrackPreferences(store)
        val sync = AnimeTrackSync(manager, repo, api, AnimePreferences(AnimePreferenceStore(store)), prefs)
        sync.trackEpisode(7, 14.0) shouldBe listOf(1L)
        coVerify(exactly = 2) { api.update(any(), any(), any(), any()) }
        coVerify(exactly = 1) { repo.insert(any()) }
        coVerify { repo.insert(track(4).copy(lastChapterRead = 12.0, status = 2)) }
        prefs.autoUpdateTrack.set(false)
        prefs.autoUpdateTrackOnMarkRead.set(AutoTrackState.NEVER)
        sync.trackEpisode(7, 10.0) shouldBe emptyList()
        sync.trackEpisode(7, 10.0, manually = true) shouldBe emptyList()
        coVerify(exactly = 1) { repo.getTracksByMangaId(7) }
    }

    @Test
    fun `player sync returns one updated row for the player to persist and skips repeated progress`() = runTest {
        val tracker = mockk<BaseTracker> {
            every { isLoggedIn } returns true
            every { getCompletionStatus() } returns 2L
        }
        val manager = mockk<TrackerManager> { every { get(1L) } returns tracker }
        val repo = mockk<TrackRepository>()
        val api = mockk<AnimeTrackApi>(relaxUnitFun = true)
        val store = InMemoryPreferenceStore()
        val prefs = TrackPreferences(store)
        val sync = AnimeTrackSync(manager, repo, api, AnimePreferences(AnimePreferenceStore(store)), prefs)
        val complete = track(1, 12.0).copy(status = 2)

        sync.sync(track(1), 14.0) shouldBe complete
        sync.sync(complete, 14.0) shouldBe null
        sync.sync(track(1), Double.NaN) shouldBe null
        prefs.autoUpdateTrack.set(false)
        sync.sync(track(1), 12.0) shouldBe null

        coVerify(exactly = 1) { api.update(complete, tracker, true, 4) }
        coVerify(exactly = 0) { repo.insert(any()) }
    }

    @Test
    fun `marking a batch seen tracks the highest episode once and unseen clears partial progress`() = runTest {
        val anime = Anime.create().copy(id = 7)
        val preferences = mockk<DownloadPreferences> {
            every { removeAfterMarkedAsRead() } returns InMemoryPreference("remove", null, true)
        }
        val titles = mockk<MangaRepository> { coEvery { getMangaById(7) } returns anime }
        val episodes = mockk<ChapterRepository>(relaxUnitFun = true)
        val downloads = mockk<AnimeDownloadManager>(relaxed = true)
        val sync = mockk<AnimeTrackSync>(relaxed = true)
        val setSeen = SetAnimeSeenStatus(preferences, titles, episodes, { downloads }, { sync })
        val first = Episode.create().copy(id = 1, mangaId = 7, chapterNumber = 1.0, lastPageRead = 40)
        val last = first.copy(id = 2, chapterNumber = 2.0)
        setSeen.await(true, last, first) shouldBe SetAnimeSeenStatus.Result.Success
        coVerify { sync.trackEpisode(last, true) }
        coVerify { downloads.removeEpisodes(listOf(last.copy(read = true), first.copy(read = true)), anime) }
        setSeen.await(false, first) shouldBe SetAnimeSeenStatus.Result.Success
        coVerify { episodes.updateAll(listOf(EpisodeUpdate(1, read = false, lastPageRead = 0))) }
        setSeen.await(true, first.copy(read = true)) shouldBe SetAnimeSeenStatus.Result.NoEpisodes
        coVerify(exactly = 1) { sync.trackEpisode(any<Episode>(), any<Boolean>()) }
    }
}
