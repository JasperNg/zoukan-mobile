package eu.kanade.tachiyomi.ui.player

import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.HosterState
import eu.kanade.tachiyomi.ui.player.loader.EpisodeLoader
import eu.kanade.tachiyomi.ui.player.loader.HosterLoader
import eu.kanade.tachiyomi.ui.player.loader.VideoLoader
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.episode.model.Episode

class PlayerLoaderTest {
    private val source = mockk<AnimeSource>()
    private val first = Video("file:///first.mp4", "720p", initialized = true)
    private val preferred = Video("file:///second.mp4", "1080p", preferred = true, initialized = true)
    private val main = Hoster(hosterName = "Main", videoList = listOf(first, preferred))
    private val alternate = Hoster(hosterName = "Alternate", lazy = true)

    @Test
    fun `downloaded video is opened without requesting a source or network hosters`() = runTest {
        val anime = Anime.create().copy(id = 12)
        val episode = Episode.create().copy(id = 31, mangaId = 12)
        val downloads = mockk<PlayerDownloadBridge>()
        coEvery { downloads.isEpisodeDownloaded(anime, episode) } returns true
        coEvery { downloads.buildLocalVideo(source, anime, episode) } returns first
        val hosters = EpisodeLoader.getHosters(episode, anime, source, downloads, downloadedOnly = true)
        hosters.single().videoList shouldBe listOf(first)
        coVerify(exactly = 0) { source.getHosterList(any()) }
    }

    @Test
    fun `a valid fallback avoids fetching a lazy hoster`() = runTest {
        val regular = main.copy(videoList = listOf(first))
        HosterLoader.getBestVideo(source, listOf(alternate, regular)) shouldBe first
        coVerify(exactly = 0) { source.getVideoList(alternate) }
    }

    @Test
    fun `automatic selection prefers the marked link and skips failed links before trying lazy hosters`() = runTest {
        val results = Channel<Video?>(Channel.UNLIMITED)
        val loader = VideoLoader(backgroundScope, { results.trySend(it) }, { results.trySend(null) })
        val backup = first.copy(videoUrl = "file:///backup.mp4")
        coEvery { source.getVideoList(alternate) } returns listOf(backup)
        loader.load(source, listOf(main, alternate))
        results.receive() shouldBe preferred
        loader.hosterState.value.last() shouldBe HosterState.Idle("Alternate")
        loader.failed()
        results.receive() shouldBe first
        loader.failed()
        results.receive() shouldBe backup
        loader.selectedIndex.value shouldBe (1 to 0)
        loader.failed()
        results.receive() shouldBe null
        loader.reset()
    }

    @Test
    fun `explicit lazy choice wins and manual mode allows retry of the same link`() = runTest {
        val results = Channel<Video?>(Channel.UNLIMITED)
        val loader = VideoLoader(backgroundScope, { results.trySend(it) }, { results.trySend(null) })
        coEvery { source.getVideoList(alternate) } returns listOf(first)
        loader.load(source, listOf(main, alternate), preferred = 1 to 0)
        results.receive() shouldBe first
        loader.failed(switchOnFailure = false)
        loader.selectedIndex.value shouldBe (-1 to -1)
        loader.select(1, 0)
        results.receive() shouldBe first
        loader.reset()
    }

    @Test
    fun `changing episodes cancels an outstanding hoster lookup`() = runTest {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        coEvery { source.getVideoList(alternate) } coAnswers {
            started.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }
        val results = Channel<Video?>(Channel.UNLIMITED)
        val loader = VideoLoader(backgroundScope, { results.trySend(it) }, { results.trySend(null) })
        loader.load(source, listOf(alternate))
        started.await()
        loader.load(source, listOf(main))
        cancelled.await()
        results.receive() shouldBe preferred
        loader.hosterState.value.size shouldBe 1
        loader.reset()
    }
}
