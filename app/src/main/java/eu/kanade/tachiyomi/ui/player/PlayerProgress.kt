package eu.kanade.tachiyomi.ui.player

import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.animesource.AnimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.episode.interactor.UpdateEpisode
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.episode.model.EpisodeUpdate
import tachiyomi.anime.domain.episode.service.getEpisodeSort
import tachiyomi.anime.domain.history.interactor.UpsertHistory
import tachiyomi.anime.domain.history.model.HistoryUpdate
import tachiyomi.anime.domain.track.interactor.GetTracks
import tachiyomi.anime.domain.track.interactor.InsertTrack
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.Date

/** Domain page fields store milliseconds for anime. MPV reports seconds. */
internal fun Episode.resumePosition(preserve: Boolean): Long = when {
    seen && !preserve -> 0
    totalSeconds > 0 && lastSecondSeen >= totalSeconds -> 0
    else -> lastSecondSeen.coerceAtLeast(0)
}

internal fun Episode.progressAt(positionMs: Long, durationMs: Long, threshold: Float): Episode {
    if (durationMs <= 0 || positionMs < 0) return this
    val position = positionMs.coerceAtMost(durationMs)
    return copy(
        lastPageRead = position,
        totalPages = durationMs,
        read = seen || (position > 0 && position >= durationMs * threshold.coerceIn(0f, 1f)),
    )
}

internal fun List<Episode>.adjacentEpisode(id: Long?, previous: Boolean): Episode? {
    val index = indexOfFirst { it.id == id }
    return if (index < 0) null else getOrNull(index + if (previous) -1 else 1)
}

/** Always retain the explicitly opened translation, even if a filter hides it in the library. */
internal suspend fun buildPlaylist(
    anime: Anime,
    episodes: List<Episode>,
    selected: Episode,
    skipSeen: Boolean,
    skipFiltered: Boolean,
    skipDupe: Boolean,
    downloadedOnly: Boolean,
    downloaded: suspend (Episode) -> Boolean,
): List<Episode> {
    val sorted = (episodes.filterNot { it.id == selected.id } + selected)
        .filter { episode ->
            when {
                episode.id == selected.id -> true
                skipSeen && episode.seen -> false
                downloadedOnly && !downloaded(episode) -> false
                !skipFiltered -> true
                else -> !(
                    (anime.unseenFilterRaw == Anime.EPISODE_SHOW_SEEN && !episode.seen) ||
                        (anime.unseenFilterRaw == Anime.EPISODE_SHOW_UNSEEN && episode.seen) ||
                        (anime.bookmarkedFilterRaw == Anime.EPISODE_SHOW_BOOKMARKED && !episode.bookmark) ||
                        (anime.bookmarkedFilterRaw == Anime.EPISODE_SHOW_NOT_BOOKMARKED && episode.bookmark) ||
                        (anime.fillermarkedFilterRaw == Anime.EPISODE_SHOW_FILLERMARKED && !episode.fillermark) ||
                        (anime.fillermarkedFilterRaw == Anime.EPISODE_SHOW_NOT_FILLERMARKED && episode.fillermark) ||
                        (anime.downloadedFilterRaw == Anime.EPISODE_SHOW_DOWNLOADED && !downloaded(episode)) ||
                        (anime.downloadedFilterRaw == Anime.EPISODE_SHOW_NOT_DOWNLOADED && downloaded(episode))
                    )
            }
        }
        .sortedWith(getEpisodeSort(anime, sortDescending = false))
    if (!skipDupe) return sorted
    val preferred = sorted.filter { it.isRecognizedNumber }.groupBy { it.episodeNumber }.mapValues { (_, group) ->
        group.firstOrNull { it.id == selected.id }
            ?: group.firstOrNull { it.scanlator == selected.scanlator }
            ?: group.first()
    }
    return sorted.filter { !it.isRecognizedNumber || preferred[it.episodeNumber]?.id == it.id }
}

internal fun AnimeSource.isPrivatePlayback(): Boolean {
    if (Injekt.get<BasePreferences>().incognitoMode.get()) return true
    val packages = Injekt.get<SourcePreferences>().incognitoExtensions.get()
    return packages.any { javaClass.name.startsWith("$it.") }
}

/**
 * Keep progress writes in playback order, including the final checkpoint after the activity closes.
 * Only immutable domain snapshots reach this worker. It never retains a view, native handle or activity.
 */
internal class PlayerProgressStore(
    private val updateEpisode: UpdateEpisode = Injekt.get(),
    private val upsertHistory: UpsertHistory = Injekt.get(),
    private val downloads: PlayerDownloadBridge = PlayerDownloadBridge.get(),
    private val trackers: PlayerTrackBridge = PlayerTrackBridge.get(),
    private val trackPreferences: TrackPreferences = Injekt.get(),
    private val getTracks: GetTracks? = Injekt.getInstanceOrNull(GetTracks::class.java),
    private val insertTrack: InsertTrack? = Injekt.getInstanceOrNull(InsertTrack::class.java),
    scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
) {
    private data class Checkpoint(
        val anime: Anime,
        val episode: Episode,
        val justCompleted: Boolean,
        val watchedMs: Long,
        val downloadOwner: Anime,
        val seenAt: Date = Date(),
    )

    private val writes = Channel<Checkpoint>(Channel.UNLIMITED)

    init {
        scope.launch {
            // A slow remote service must not hold up the next episode's local checkpoint.
            // Keep tracker updates serial, so an older response cannot overtake a newer one.
            val completions = Channel<Pair<Long, Double>>(Channel.UNLIMITED)
            launch {
                for ((animeId, number) in completions) {
                    safely { syncTracks(animeId, number) }
                }
            }
            try {
                for (item in writes) {
                    val episode = item.episode
                    safely {
                        updateEpisode.await(
                            EpisodeUpdate(
                                id = episode.id,
                                read = if (episode.seen) true else null,
                                lastPageRead = episode.lastSecondSeen,
                                totalPages = episode.totalSeconds,
                            ),
                        )
                    }
                    safely { upsertHistory.await(HistoryUpdate(episode.id, item.seenAt, item.watchedMs)) }
                    if (item.justCompleted) {
                        safely { downloads.deleteEpisodeIfNeeded(item.downloadOwner, episode) }
                        if (episode.isRecognizedNumber && trackPreferences.autoUpdateTrack.get()) {
                            completions.trySend(item.anime.id to episode.episodeNumber)
                        }
                    }
                }
            } finally {
                completions.close()
            }
        }
    }

    fun save(
        anime: Anime,
        episode: Episode,
        justCompleted: Boolean,
        watchedMs: Long = 0,
        downloadOwner: Anime = anime,
    ) {
        writes.trySend(Checkpoint(anime, episode, justCompleted, watchedMs, downloadOwner))
    }

    fun close() {
        writes.close()
    }

    private suspend fun syncTracks(animeId: Long, episodeNumber: Double) {
        if (getTracks == null || insertTrack == null) return
        for (track in getTracks.await(animeId)) {
            safely {
                val refreshed = trackers.sync(track, episodeNumber) ?: return@safely
                if (refreshed.id == track.id && refreshed.animeId == animeId &&
                    refreshed.trackerId == track.trackerId && refreshed.remoteId == track.remoteId &&
                    refreshed.lastEpisodeSeen >= track.lastEpisodeSeen
                ) {
                    insertTrack.await(refreshed)
                }
            }
        }
    }

    private suspend fun safely(block: suspend () -> Unit) {
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logcat(LogPriority.ERROR, error) { "Unable to persist playback progress" }
        }
    }
}
