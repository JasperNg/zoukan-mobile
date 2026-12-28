package tachiyomi.anime.domain.track.interactor

import logcat.LogPriority
import tachiyomi.anime.domain.track.repository.TrackRepository
import tachiyomi.core.common.util.system.logcat

class DeleteTrack(
    private val trackRepository: TrackRepository,
) {

    suspend fun await(mangaId: Long, trackerId: Long) {
        try {
            trackRepository.delete(mangaId, trackerId)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
        }
    }
}
