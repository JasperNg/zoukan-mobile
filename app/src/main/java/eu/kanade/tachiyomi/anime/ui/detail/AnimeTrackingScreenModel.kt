package eu.kanade.tachiyomi.anime.ui.detail

import cafe.adriel.voyager.core.model.StateScreenModel
import eu.kanade.domain.anime.track.AnimeTrackSync
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.presentation.util.ioCoroutineScope
import eu.kanade.tachiyomi.anime.data.track.AnimeTrackApi
import eu.kanade.tachiyomi.anime.preferences.AnimePreferences
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.anime.domain.track.model.Track
import tachiyomi.anime.domain.track.repository.TrackRepository
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal class AnimeTrackingScreenModel(
    private val animeId: Long,
    private val trackers: TrackerManager = Injekt.get(),
    private val tracks: TrackRepository = Injekt.get(),
    private val sync: AnimeTrackSync = Injekt.get(),
    private val api: AnimeTrackApi = Injekt.get(),
    private val animePreferences: AnimePreferences = Injekt.get(),
    private val trackPreferences: TrackPreferences = Injekt.get(),
    private val catalogueFor: (Tracker) -> AnimeTrackerCatalogue = ::AnimeTrackerCatalogue,
) : StateScreenModel<AnimeTrackingScreenModel.State>(State()) {
    data class State(
        val accounts: List<Tracker> = emptyList(),
        val searching: Tracker? = null,
        val results: List<AnimeMatch>? = null,
        val busy: Boolean = false,
        val synced: Boolean = false,
        val error: String? = null,
        val syncErrors: Map<String, String?> = emptyMap(),
    )

    init {
        ioCoroutineScope.launch {
            trackers.loggedInTrackersFlow().collect { loggedIn ->
                mutableState.update { it.copy(accounts = loggedIn.filter { tracker -> tracker.id in 1L..5L }) }
            }
        }
    }

    fun select(tracker: Tracker?) {
        mutableState.update { it.copy(searching = tracker, results = null, error = null, synced = false, syncErrors = emptyMap()) }
    }

    fun search(query: String) = runRequest {
        val tracker = state.value.searching ?: return@runRequest
        val results = catalogueFor(tracker).search(query.trim())
        mutableState.update { if (it.searching == tracker) it.copy(results = results) else it }
    }

    fun bind(item: AnimeMatch) = runRequest {
        val tracker = state.value.searching ?: return@runRequest
        val catalogue = catalogueFor(tracker)
        val remote = catalogue.progress(item.remoteId)
        val libraryId = if (remote == null) catalogue.createCollection(item.remoteId) else remote.libraryId
        val track = linkedTrack(animeId, tracker, item, remote, libraryId)
        if (remote == null && tracker.id !in listOf(TrackerManager.KITSU, 5L)) {
            api.update(track, tracker, completed = false)
        }
        tracks.insert(track)
        select(null)
    }

    fun unlink(trackerId: Long) = runRequest { tracks.delete(animeId, trackerId) }

    fun syncNow(episodeNumber: Double) = runRequest {
        val linked = tracks.getTracksByMangaId(animeId).filter { sync.isLoggedIn(it.trackerId) }
        val failures = mutableMapOf<Long, String?>()
        // Read before pushing. A failed lookup must not overwrite a newer position on another device.
        val refreshed = linked.mapNotNull { track ->
            try {
                refresh(track)
            } catch (e: Exception) {
                e.rethrowIfFatal()
                failures[track.trackerId] = e.localizedMessage
                null
            }
        }
        if (refreshed.isNotEmpty()) tracks.insertAll(refreshed)
        if (episodeNumber >= 1 && episodeNumber.isFinite()) {
            if (failures.isEmpty() && animePreferences.trackEpisodes().get() && trackPreferences.autoUpdateTrack.get()) {
                sync.trackEpisode(animeId, episodeNumber).forEach { failures[it] = null }
            } else {
                // The automatic sync visits all accounts. For a partial refresh or disabled automatic
                // sync, restrict this explicit action to accounts whose progress was read successfully.
                for (track in refreshed) {
                    try {
                        pushProgress(track, episodeNumber)
                    } catch (e: Exception) {
                        e.rethrowIfFatal()
                        failures[track.trackerId] = e.localizedMessage
                    }
                }
            }
        }
        val errors = failures.mapKeys { (id, _) -> trackers.get(id)?.name ?: id.toString() }
        mutableState.update { it.copy(synced = errors.isEmpty(), syncErrors = errors) }
    }

    private suspend fun refresh(track: Track): Track {
        val tracker = trackers.get(track.trackerId) ?: return track
        val remote = catalogueFor(tracker).progress(track.remoteId) ?: return track
        return track.copy(
            lastChapterRead = remote.seen.toDouble(),
            libraryId = remote.libraryId ?: track.libraryId,
            score = remote.score,
            status = if (remote.seen > 0 && remote.seen == track.totalEpisodes) tracker.getCompletionStatus() else track.status,
        )
    }

    private suspend fun pushProgress(track: Track, episodeNumber: Double) {
        val progress = episodeNumber.toLong().coerceAtMost(track.totalEpisodes.takeIf { it > 0 } ?: Long.MAX_VALUE)
        if (progress <= track.lastEpisodeSeen || progress > Int.MAX_VALUE) return
        val tracker = trackers.get(track.trackerId)
        val complete = progress == track.totalEpisodes
        val updated = track.copy(
            lastChapterRead = progress.toDouble(),
            status = if (complete) tracker?.getCompletionStatus() ?: 2L else tracker?.getReadingStatus() ?: 1L,
        )
        api.update(updated, tracker, complete, track.lastEpisodeSeen.toInt())
        tracks.insert(updated)
    }

    private fun runRequest(block: suspend () -> Unit) {
        if (state.value.busy) return
        mutableState.update { it.copy(busy = true, error = null, synced = false, syncErrors = emptyMap()) }
        ioCoroutineScope.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logcat(LogPriority.ERROR, error)
                mutableState.update { it.copy(error = error.localizedMessage.orEmpty()) }
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
    }
}

internal fun linkedTrack(
    animeId: Long,
    tracker: Tracker,
    item: AnimeMatch,
    remote: RemoteProgress?,
    libraryId: Long?,
) = Track(
    id = 0L,
    mangaId = animeId,
    trackerId = tracker.id,
    remoteId = item.remoteId,
    libraryId = libraryId,
    title = item.title,
    lastChapterRead = remote?.seen?.toDouble() ?: 0.0,
    totalChapters = item.episodes,
    status = if (item.episodes > 0 && remote?.seen == item.episodes) tracker.getCompletionStatus() else tracker.getReadingStatus(),
    score = remote?.score ?: 0.0,
    remoteUrl = item.url,
    startDate = 0L,
    finishDate = 0L,
    private = false,
)
