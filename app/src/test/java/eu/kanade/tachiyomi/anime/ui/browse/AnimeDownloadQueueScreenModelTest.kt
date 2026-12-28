package eu.kanade.tachiyomi.anime.ui.browse

import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadManager
import eu.kanade.tachiyomi.anime.data.download.model.AnimeDownload
import eu.kanade.tachiyomi.anime.ui.download.AnimeDownloadQueueScreenModel
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.episode.model.Episode

internal class AnimeDownloadQueueScreenModelTest {
    private fun download(id: Long) = AnimeDownload(
        source = mockk(),
        anime = Anime.create().copy(id = 8L),
        episode = Episode.create().copy(id = id, mangaId = 8L),
    )

    @Test
    fun `queue reflects running state and uses the current snapshot when an episode completes during a drag`() {
        val first = download(1)
        val second = download(2)
        val third = download(3)
        val liveQueue = MutableStateFlow(listOf(first, second, third))
        val started = MutableStateFlow(true)
        val manager = mockk<AnimeDownloadManager>(relaxUnitFun = true) {
            every { queueState } returns liveQueue
            every { isDownloaderRunning } returns started
            every { pauseDownloads() } returns mockk()
        }
        val model = AnimeDownloadQueueScreenModel(manager)
        model.running.value shouldBe true
        model.pause()
        started.value = false
        model.running.value shouldBe false
        model.resume()
        liveQueue.value = listOf(second, third)
        model.queue.value shouldBe listOf(second, third)
        model.changeOrder(first, 1)
        model.changeOrder(second, 2)
        model.changeOrder(second, 0)
        verify(exactly = 0) { manager.reorderQueue(any()) }

        model.changeOrder(third, 0)
        model.cancel(second)
        model.clear()
        verify(exactly = 1) {
            manager.reorderQueue(listOf(third, second))
            manager.cancelQueuedDownloads(listOf(second))
            manager.clearQueue()
            manager.pauseDownloads()
            manager.startDownloads()
        }
    }
}
