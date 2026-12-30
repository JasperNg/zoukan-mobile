package eu.kanade.tachiyomi.anime.ui.stats

import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.tachiyomi.animesource.model.SAnime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import tachiyomi.anime.domain.history.interactor.GetTotalReadDuration
import tachiyomi.anime.domain.library.model.LibraryManga
import tachiyomi.anime.domain.manga.interactor.GetLibraryManga
import tachiyomi.anime.domain.track.interactor.GetTracksPerManga
import tachiyomi.anime.domain.track.model.Track
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class AnimeStatsScreenModel(
    private val getLibrary: GetLibraryManga = Injekt.get(),
    private val getDuration: GetTotalReadDuration = Injekt.get(),
    private val getTracks: GetTracksPerManga = Injekt.get(),
) : StateScreenModel<AnimeStatsScreenModel.State>(State.Loading) {

    sealed interface State {
        data object Loading : State
        data class Failed(val message: String) : State
        data class Stats(
            val titles: Int,
            val completed: Int,
            val started: Int,
            val local: Int,
            val watchMillis: Long,
            val episodes: Long,
            val seen: Long,
            val trackedTitles: Int,
            val trackerCounts: Map<Long, Int>,
            val meanScore: Double? = null,
        ) : State
    }

    private var observation: Job? = null

    init {
        refresh()
    }

    fun refresh() {
        observation?.cancel()
        observation = screenModelScope.launch {
            combine(getLibrary.subscribe(), getTracks.subscribe()) { library, tracks ->
                summarize(library, tracks, getDuration.await())
            }
                .flowOn(Dispatchers.Default)
                .catch { mutableState.value = State.Failed(it.message ?: it.toString()) }
                .collect { mutableState.value = it }
        }
    }

    internal companion object {
        fun summarize(library: List<LibraryManga>, tracks: Map<Long, List<Track>>, duration: Long): State.Stats {
            val entries = library.distinctBy { it.id }
            val tracked = entries.mapNotNull { entry -> tracks[entry.id]?.takeIf { it.isNotEmpty() } }
            val scores = tracked.mapNotNull { rows ->
                rows.distinctBy { it.trackerId }.map { it.score }.filter { it > 0 }.average().takeIf { it.isFinite() }
            }
            return State.Stats(
                meanScore = scores.average().takeIf { it.isFinite() },
                titles = entries.size,
                completed = entries.count {
                    it.manga.status == SAnime.COMPLETED.toLong() && it.totalChapters > 0 && it.readCount >= it.totalChapters
                },
                started = entries.count { it.hasStarted },
                local = entries.count { it.manga.source == LocalAnimeSource.ID },
                watchMillis = duration,
                episodes = entries.sumOf { it.totalChapters },
                seen = entries.sumOf { it.readCount },
                trackedTitles = tracked.size,
                trackerCounts = tracked.flatMap { rows -> rows.map { it.trackerId }.distinct() }
                    .groupingBy { it }.eachCount().toSortedMap(),
            )
        }
    }
}
