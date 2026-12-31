package eu.kanade.tachiyomi.anime.ui.detail

import eu.kanade.domain.anime.interactor.SetAnimeSeenStatus
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadManager
import eu.kanade.tachiyomi.anime.data.download.model.AnimeDownload
import eu.kanade.tachiyomi.data.download.index.DownloadIndexCoordinator
import eu.kanade.tachiyomi.data.download.index.DownloadIndexState
import eu.kanade.tachiyomi.data.download.index.DownloadMedia
import eu.kanade.tachiyomi.data.download.index.IndexReadiness
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tachiyomi.anime.domain.anime.interactor.GetAnime
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.episode.interactor.GetEpisode
import tachiyomi.anime.domain.episode.interactor.UpdateEpisode
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.episode.model.EpisodeUpdate
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal fun animeDownloadCoordinator(): DownloadIndexCoordinator? =
    Injekt.getInstanceOrNull(DownloadIndexCoordinator::class.java)

// A missing coordinator is the legacy/test configuration. A restoring index is never an empty index.
internal fun DownloadIndexCoordinator?.animeRevisions(): Flow<DownloadIndexState?> =
    this?.state(DownloadMedia.ANIME)?.distinctUntilChangedBy { it.revision to it.readiness } ?: flowOf(null)

internal val DownloadIndexState?.downloadsReady get() = this == null || readiness == IndexReadiness.READY

internal enum class EpisodeBatchAction { Seen, Unseen, Bookmark, Unbookmark, Fillermark, Unfillermark, Download, Delete }

/** Both the detail page and grouped updates act on the episode's owning source, including merged entries. */
internal class EpisodeActions(
    private val downloads: AnimeDownloadManager = Injekt.get(),
    private val getAnime: GetAnime = Injekt.get(),
    private val getEpisode: GetEpisode = Injekt.get(),
    private val seenStatus: SetAnimeSeenStatus = Injekt.get(),
    private val updateEpisode: UpdateEpisode? = null,
) {
    private val seenLock = Mutex()
    val queue = downloads.queueState.map { items -> items.associateBy { it.episode.id } }

    fun isDownloaded(anime: Anime, episode: Episode) =
        isDownloaded(anime.ogTitle, anime.source, episode.name, episode.scanlator)

    fun isDownloaded(title: String, sourceId: Long, episodeName: String, scanlator: String?) =
        downloads.isEpisodeDownloaded(episodeName, scanlator, title, sourceId)

    suspend fun toggleSeen(episodeId: Long) = seenLock.withLock {
        val episode = requireNotNull(getEpisode.await(episodeId))
        seenStatus.await(!episode.seen, episode).throwOnError()
    }

    suspend fun applySelection(ids: Set<Long>, action: EpisodeBatchAction): Boolean {
        when (action) {
            EpisodeBatchAction.Seen, EpisodeBatchAction.Unseen -> seenLock.withLock {
                val episodes = ids.mapNotNull { getEpisode.await(it) }
                seenStatus.await(action == EpisodeBatchAction.Seen, *episodes.toTypedArray()).throwOnError()
            }
            EpisodeBatchAction.Bookmark, EpisodeBatchAction.Unbookmark -> {
                (updateEpisode ?: Injekt.get()).awaitAll(
                    ids.map { EpisodeUpdate(id = it, bookmark = action == EpisodeBatchAction.Bookmark) },
                )
            }
            EpisodeBatchAction.Fillermark, EpisodeBatchAction.Unfillermark -> {
                (updateEpisode ?: Injekt.get()).awaitAll(
                    ids.map { EpisodeUpdate(id = it, fillermark = action == EpisodeBatchAction.Fillermark) },
                )
            }
            EpisodeBatchAction.Download, EpisodeBatchAction.Delete -> {
                val op = if (action == EpisodeBatchAction.Download) ChapterDownloadAction.START else ChapterDownloadAction.DELETE
                var success = true
                for (id in ids) if (!download(id, op)) success = false
                return success
            }
        }
        return true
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
            }
        }
        return true
    }
}

internal fun SetAnimeSeenStatus.Result.throwOnError() {
    if (this is SetAnimeSeenStatus.Result.InternalError) throw error
}
