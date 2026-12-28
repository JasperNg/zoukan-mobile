package eu.kanade.tachiyomi.ui.player

import eu.kanade.domain.track.service.TrackPreferences
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.episode.interactor.UpdateEpisode
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.episode.model.EpisodeUpdate
import tachiyomi.anime.domain.history.interactor.UpsertHistory
import tachiyomi.anime.domain.history.model.HistoryUpdate
import tachiyomi.anime.domain.track.interactor.GetTracks
import tachiyomi.anime.domain.track.interactor.InsertTrack
import tachiyomi.anime.domain.track.model.Track

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerProgressStoreTest {
    private val anime = Anime.create().copy(id = 12)
    private val child = anime.copy(id = 14)
    private val episode = Episode.create().copy(id = 31, mangaId = child.id, chapterNumber = 2.0)
    private val track = Track(
        id = 45,
        mangaId = anime.id,
        trackerId = 1,
        remoteId = 52,
        libraryId = null,
        title = "Anime",
        lastChapterRead = 1.0,
        totalChapters = 12,
        status = 1,
        score = 0.0,
        remoteUrl = "",
        startDate = 0,
        finishDate = 0,
        private = false,
    )

    private val updates = mutableListOf<EpisodeUpdate>()
    private val histories = mutableListOf<HistoryUpdate>()
    private val inserts = mutableListOf<Track>()
    private val updateEpisode = mockk<UpdateEpisode> {
        coEvery { await(capture(updates)) } returns Unit
    }
    private val history = mockk<UpsertHistory> {
        coEvery { await(capture(histories)) } returns Unit
    }
    private val downloads = mockk<PlayerDownloadBridge>(relaxUnitFun = true)
    private val preferences = mockk<TrackPreferences> {
        every { autoUpdateTrack.get() } returns true
    }
    private val getTracks = mockk<GetTracks> {
        coEvery { await(anime.id) } returns listOf(track)
    }
    private val insert = mockk<InsertTrack> {
        coEvery { await(capture(inserts)) } returns Unit
    }

    @Test
    fun `closing drains checkpoints in order and only completing triggers cleanup and tracker sync`() = runTest {
        val reconciled = track.copy(lastChapterRead = 4.0)
        val synced = mutableListOf<Double>()
        val bridge = PlayerTrackBridge { current, number ->
            current shouldBe track
            synced += number
            reconciled
        }
        val store = PlayerProgressStore(updateEpisode, history, downloads, bridge, preferences, getTracks, insert, this)
        val partial = episode.progressAt(20_000, 100_000, 0.85f)
        val complete = partial.progressAt(85_000, 100_000, 0.85f)
        store.save(anime, partial, false, 4_000, child)
        store.save(anime, complete, true, 5_000, child)
        store.save(anime, complete.progressAt(90_000, 100_000, 0.85f), false, 1_000, child)
        store.close()
        advanceUntilIdle()

        updates.map { it.lastPageRead } shouldBe listOf(20_000L, 85_000L, 90_000L)
        updates.map { it.read } shouldBe listOf(null, true, true)
        histories.map { it.chapterId } shouldBe List(3) { episode.id }
        histories.map { it.sessionReadDuration } shouldBe listOf(4_000L, 5_000L, 1_000L)
        coVerify(exactly = 1) { downloads.deleteEpisodeIfNeeded(child, complete) }
        synced shouldBe listOf(2.0)
        inserts shouldBe listOf(reconciled)
    }

    @Test
    fun `delayed tracker responses are serialized while local updates proceed independently`() = runTest {
        val response = CompletableDeferred<Unit>()
        val synced = mutableListOf<Double>()
        val bridge = PlayerTrackBridge { current, number ->
            synced += number
            if (number == 2.0) response.await()
            current.copy(lastChapterRead = number)
        }
        val store = PlayerProgressStore(updateEpisode, history, downloads, bridge, preferences, getTracks, insert, this)
        val complete = episode.progressAt(95_000, 100_000, 0.85f)
        store.save(anime, complete, true)
        store.save(anime, complete.copy(id = 32, chapterNumber = 3.0), true)
        store.close()
        advanceUntilIdle()
        updates.map { it.id } shouldBe listOf(31L, 32L)
        synced shouldBe listOf(2.0)
        response.complete(Unit)
        advanceUntilIdle()
        inserts.map { it.lastEpisodeSeen } shouldBe listOf(2.0, 3.0)
    }

    @Test
    fun `responses for other titles and older progress cannot replace a linked record`() = runTest {
        val bridge = PlayerTrackBridge { linked, number ->
            when (number) {
                2.0 -> linked.copy(remoteId = 99)
                3.0 -> linked.copy(lastChapterRead = 0.0)
                else -> null
            }
        }
        val store = PlayerProgressStore(updateEpisode, history, downloads, bridge, preferences, getTracks, insert, this)
        val complete = episode.progressAt(95_000, 100_000, 0.85f)
        store.save(anime, complete, true)
        store.save(anime, complete.copy(id = 32, chapterNumber = 3.0), true)
        store.save(anime, complete.copy(id = 33, chapterNumber = 4.0), true)
        store.close()
        advanceUntilIdle()
        inserts.size shouldBe 0
        histories.size shouldBe 3
    }

    @Test
    fun `disabling automatic tracking leaves local progress and history enabled`() = runTest {
        every { preferences.autoUpdateTrack.get() } returns false
        val bridge = PlayerTrackBridge { _, _ -> error("Unexpected tracker request") }
        val store = PlayerProgressStore(updateEpisode, history, downloads, bridge, preferences, getTracks, insert, this)
        store.save(anime, episode.progressAt(90_000, 100_000, 0.85f), true)
        store.close()
        advanceUntilIdle()
        coVerify(exactly = 0) { getTracks.await(anime.id) }
        updates.single().read shouldBe true
        histories.single().chapterId shouldBe episode.id
    }
}
