package eu.kanade.tachiyomi.anime.ui.browse

import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import tachiyomi.anime.domain.source.interactor.GetRemoteManga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class AnimeGlobalSearchScreenModel(
    query: String = "",
    private val sources: AnimeSourceManager = Injekt.get(),
    private val preferences: AnimeSourcePreferences = Injekt.get(),
    private val remote: GetRemoteManga = Injekt.get(),
) : StateScreenModel<AnimeGlobalSearchScreenModel.State>(State(input = query)) {

    data class Result(val source: AnimeCatalogueSource, val preview: AnimePreview = AnimePreview())

    data class State(
        val input: String = "",
        val query: String = "",
        val results: List<Result>? = null,
    )

    private val permits = Semaphore(6)
    private var searchJob: Job? = null
    private val retries = mutableMapOf<Long, Job>()

    init {
        if (query.isNotBlank()) search(query)
    }

    fun editQuery(text: String?) {
        mutableState.update { it.copy(input = text.orEmpty()) }
    }

    fun search(text: String) {
        val query = text.trim()
        if (query.isEmpty()) return
        searchJob?.cancel()
        retries.values.forEach { it.cancel() }
        retries.clear()
        mutableState.value = State(input = query, query = query)
        searchJob = screenModelScope.launch {
            sources.isInitialized.first { it }
            val pinned = preferences.pinnedSources().get()
            val results = sources.getVisibleCatalogueSources()
                .sortedWith(
                    compareBy<AnimeCatalogueSource> { it.id.toString() !in pinned }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
                )
                .map { Result(it) }
            mutableState.update { it.copy(results = results) }
            results.forEach { row ->
                launch { load(query, row.source) }
            }
        }
    }

    fun retry(source: AnimeCatalogueSource) {
        val current = state.value
        if (current.results.orEmpty().none { it.source.id == source.id && it.preview.error != null }) return
        updateRow(current.query, source, AnimePreview())
        retries[source.id] = screenModelScope.launch { load(current.query, source) }
    }

    private suspend fun load(query: String, source: AnimeCatalogueSource) {
        val preview = permits.withPermit { remote.preview(source, AnimeListing(query)) }
        currentCoroutineContext().ensureActive()
        updateRow(query, source, preview)
    }

    private fun updateRow(query: String, source: AnimeCatalogueSource, preview: AnimePreview) {
        mutableState.update { current ->
            if (current.query != query) return@update current
            current.copy(
                results = current.results?.map { if (it.source.id == source.id) it.copy(preview = preview) else it },
            )
        }
    }
}
