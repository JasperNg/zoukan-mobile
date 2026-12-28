package eu.kanade.tachiyomi.anime.ui.download

import cafe.adriel.voyager.core.model.ScreenModel
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadManager
import eu.kanade.tachiyomi.anime.data.download.model.AnimeDownload
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class AnimeDownloadQueueScreenModel(
    private val manager: AnimeDownloadManager = Injekt.get(),
) : ScreenModel {
    val queue = manager.queueState
    val running = manager.isDownloaderRunning

    fun pause() {
        manager.pauseDownloads()
    }

    fun resume() = manager.startDownloads()

    fun cancel(download: AnimeDownload) = manager.cancelQueuedDownloads(listOf(download))

    fun clear() = manager.clearQueue()

    fun changeOrder(download: AnimeDownload, index: Int) {
        // A download may have completed since the drag started.
        val current = queue.value.toMutableList()
        val from = current.indexOfFirst { it.episode.id == download.episode.id }
        if (from == -1 || index !in current.indices || index == from) return
        current.add(index, current.removeAt(from))
        manager.reorderQueue(current)
    }
}
