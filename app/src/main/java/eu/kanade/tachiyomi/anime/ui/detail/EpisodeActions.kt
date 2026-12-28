package eu.kanade.tachiyomi.anime.ui.detail

import eu.kanade.domain.anime.interactor.SetAnimeSeenStatus
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadManager
import eu.kanade.tachiyomi.anime.data.download.model.AnimeDownload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tachiyomi.anime.domain.anime.interactor.GetAnime
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.episode.interactor.GetEpisode
import tachiyomi.anime.domain.episode.model.Episode
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** Both the detail page and grouped updates act on the episode's owning source, including merged entries. */
internal class EpisodeActions(
    private val downloads: AnimeDownloadManager = Injekt.get(),
    private val getAnime: GetAnime = Injekt.get(),
    private val getEpisode: GetEpisode = Injekt.get(),
    private val seenStatus: SetAnimeSeenStatus = Injekt.get(),
) {
    private val changes = MutableStateFlow(0)
    private val seenLock = Mutex()
    val queue = combine(downloads.queueState, changes) { items, _ -> items.associateBy { it.episode.id } }

    fun isDownloaded(anime: Anime, episode: Episode) =
        isDownloaded(anime.ogTitle, anime.source, episode.name, episode.scanlator)

    fun isDownloaded(title: String, sourceId: Long, episodeName: String, scanlator: String?) =
        downloads.isEpisodeDownloaded(episodeName, scanlator, title, sourceId)

    suspend fun toggleSeen(episodeId: Long) = seenLock.withLock {
        val episode = requireNotNull(getEpisode.await(episodeId))
        seenStatus.await(!episode.seen, episode).throwOnError()
        invalidate()
    }

    suspend fun download(episodeId: Long, action: ChapterDownloadAction): Boolean {
        when (action) {
            ChapterDownloadAction.START_NOW -> downloads.startDownloadNow(episodeId)
            ChapterDownloadAction.CANCEL -> {
                downloads.getQueuedDownloadOrNull(episodeId)?.let { downloads.cancelQueuedDownloads(listOf(it)) }
            }
            ChapterDownloadAction.START, ChapterDownloadAction.DELETE -> {
                if (action == ChapterDownloadAction.START &&
                    downloads.getQueuedDownloadOrNull(episodeId)?.status == AnimeDownload.State.ERROR
                ) {
                    downloads.startDownloadNow(episodeId)
                    return true
                }
                val episode = requireNotNull(getEpisode.await(episodeId))
                val anime = requireNotNull(getAnime.await(episode.animeId))
                if (action == ChapterDownloadAction.START) {
                    return downloads.enqueue(anime, listOf(episode))
                }
                downloads.removeEpisodes(listOf(episode), anime)
                invalidate()
                return !isDownloaded(anime, episode)
            }
        }
        return true
    }

    fun invalidate() = changes.update { it + 1 }
}

internal fun SetAnimeSeenStatus.Result.throwOnError() {
    if (this is SetAnimeSeenStatus.Result.InternalError) throw error
}
