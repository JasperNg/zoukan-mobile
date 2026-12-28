package eu.kanade.tachiyomi.anime.ui.detail

import cafe.adriel.voyager.core.model.StateScreenModel
import eu.kanade.domain.anime.model.toSAnime
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.presentation.util.ioCoroutineScope
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.data.track.TrackerManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.track.model.Track
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal data class AnimeSuggestion(
    val title: String,
    val thumbnail: String?,
    val sourceId: Long = -1,
    val remote: SAnime? = null,
)

/** Keep results across lazy-list disposal. Source callbacks may deliver several batches concurrently. */
internal class AnimeSuggestions(
    private val sources: AnimeSourceManager = Injekt.get(),
    private val trackers: TrackerManager = Injekt.get(),
    private val preferences: SourcePreferences = Injekt.get(),
) : StateScreenModel<AnimeSuggestions.State>(State()) {
    data class State(
        val loading: Boolean = false,
        val failed: Boolean = false,
        val related: List<AnimeSuggestion> = emptyList(),
        val recommended: List<AnimeSuggestion> = emptyList(),
    )

    private var loader: Job? = null
    private var key: Pair<Long, List<Pair<Long, Long>>>? = null

    fun load(anime: Anime, tracks: List<Track>, force: Boolean = false) {
        val ids = anime.id to tracks.map { it.trackerId to it.remoteId }
        if (key == ids && !force) return
        key = ids
        loader?.cancel()
        mutableState.value = State(loading = true)
        loader = ioCoroutineScope.launch {
            coroutineScope {
                launch {
                    fetch {
                        if (!preferences.relatedMangas.get()) return@fetch
                        sources.isInitialized.first { it }
                        val source = sources.get(anime.source) as? AnimeCatalogueSource ?: return@fetch
                        source.getRelatedAnimeList(anime.toSAnime(), ::failed) { batch, _ ->
                            val rows = batch.second.filter { it.url.isNotBlank() && it.url != anime.url }
                                .map { AnimeSuggestion(it.title, it.thumbnail_url, source.id, it) }
                            mutableState.update { state ->
                                state.copy(related = (state.related + rows).distinctBy { it.remote?.url }.take(24))
                            }
                        }
                    }
                }
                tracks.filter { it.trackerId in 1L..2L }.forEach { track ->
                    launch {
                        fetch {
                            val tracker = trackers.get(track.trackerId)?.takeIf { it.isLoggedIn } ?: return@fetch
                            val rows = AnimeTrackerCatalogue(tracker).recommendations(track.remoteId)
                                .map { AnimeSuggestion(it.title, it.thumbnail) }
                            mutableState.update { state ->
                                state.copy(recommended = (state.recommended + rows).distinctBy { it.title.lowercase() }.take(24))
                            }
                        }
                    }
                }
            }
            mutableState.update { it.copy(loading = false) }
        }
    }

    private suspend fun fetch(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            failed(e)
        }
    }

    private fun failed(e: Throwable) {
        e.rethrowIfFatal()
        logcat(LogPriority.WARN, e)
        mutableState.update { it.copy(failed = true) }
    }
}
