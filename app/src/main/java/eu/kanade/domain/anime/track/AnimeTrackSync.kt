package eu.kanade.domain.anime.track

import eu.kanade.domain.track.model.AutoTrackState
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.anime.data.track.AnimeTrackApi
import eu.kanade.tachiyomi.anime.preferences.AnimePreferences
import eu.kanade.tachiyomi.data.track.TrackerManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.track.repository.TrackRepository
import tachiyomi.core.common.util.system.logcat

/** Push progress only for linked anime entries. The shared manga tracker update() also writes to the manga DB. */
class AnimeTrackSync(
    private val trackers: TrackerManager,
    private val tracks: TrackRepository,
    private val api: AnimeTrackApi,
    private val preferences: AnimePreferences,
    private val trackPreferences: TrackPreferences,
) {
    private val updates = Mutex()

    fun isLoggedIn(trackerId: Long): Boolean = when (trackerId) {
        in 1L..5L -> trackers.get(trackerId)?.isLoggedIn == true
        AnimeTrackApi.SIMKL -> trackers.get(trackerId)?.isLoggedIn ?: api.simklToken().isNotBlank()
        else -> false
    }

    suspend fun trackEpisode(episode: Episode, manually: Boolean = false) =
        trackEpisode(episode.animeId, episode.episodeNumber, manually)

    /** Return the IDs of trackers that failed. One service being offline must not block the others. */
    suspend fun trackEpisode(animeId: Long, episodeNumber: Double, manually: Boolean = false): List<Long> {
        if (!preferences.trackEpisodes().get() || !episodeNumber.isFinite() || episodeNumber < 1) return emptyList()
        if (manually && trackPreferences.autoUpdateTrackOnMarkRead.get() != AutoTrackState.ALWAYS) return emptyList()
        if (!manually && !trackPreferences.autoUpdateTrack.get()) return emptyList()
        return withContext(Dispatchers.IO) {
            updates.withLock {
                val failures = mutableListOf<Long>()
                for (track in tracks.getTracksByMangaId(animeId)) {
                    val trackerId = track.trackerId
                    try {
                        if (!isLoggedIn(trackerId)) continue
                        val progress = episodeNumber.toLong().coerceAtMost(track.totalEpisodes.takeIf { it > 0 } ?: Long.MAX_VALUE)
                        if (progress <= track.lastEpisodeSeen || progress > Int.MAX_VALUE) continue
                        val completed = progress == track.totalEpisodes
                        val tracker = trackers.get(trackerId)
                        val updated = track.copy(
                            lastChapterRead = progress.toDouble(),
                            status = if (completed) tracker?.getCompletionStatus() ?: 2 else tracker?.getReadingStatus() ?: 1,
                        )
                        api.update(updated, tracker, completed, track.lastEpisodeSeen.toInt())
                        tracks.insert(updated)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failures += trackerId
                        logcat(LogPriority.ERROR, e) { "Could not update anime tracker $trackerId" }
                    }
                }
                failures
            }
        }
    }
}
