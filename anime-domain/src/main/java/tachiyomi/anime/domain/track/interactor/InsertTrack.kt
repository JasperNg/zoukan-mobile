package tachiyomi.anime.domain.track.interactor

import logcat.LogPriority
import tachiyomi.anime.domain.track.model.Track
import tachiyomi.anime.domain.track.repository.TrackRepository
import tachiyomi.core.common.util.system.logcat

class InsertTrack(
    private val trackRepository: TrackRepository,
) {

    suspend fun await(track: Track) {
        try {
            trackRepository.insert(track)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
        }
    }

    suspend fun awaitAll(tracks: List<Track>) {
        try {
            trackRepository.insertAll(tracks)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
        }
    }
}
