package eu.kanade.tachiyomi.anime.ui.history

import eu.kanade.presentation.util.ioCoroutineScope
import eu.kanade.tachiyomi.anime.ui.detail.AnimeLoadObserver
import eu.kanade.tachiyomi.anime.ui.detail.AnimeStateScreenModel
import eu.kanade.tachiyomi.util.lang.toLocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEmpty
import kotlinx.coroutines.flow.update
import tachiyomi.anime.domain.history.interactor.GetHistory
import tachiyomi.anime.domain.history.interactor.GetNextChapters
import tachiyomi.anime.domain.history.interactor.RemoveHistory
import tachiyomi.anime.domain.history.model.HistoryWithRelations
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.time.LocalDate

internal sealed interface HistoryRemoval {
    data class Episode(val historyId: Long) : HistoryRemoval
    data class Series(val animeId: Long) : HistoryRemoval
    data object All : HistoryRemoval
}

internal class AnimeHistoryScreenModel(
    getHistory: GetHistory = Injekt.get(),
    private val nextEpisodes: GetNextChapters = Injekt.get(),
    private val removeHistory: RemoveHistory = Injekt.get(),
) : AnimeStateScreenModel<AnimeHistoryScreenModel.State>(State()) {
    data class State(
        val loading: Boolean = true,
        val loadError: String? = null,
        val query: String? = null,
        val days: Map<LocalDate, List<HistoryWithRelations>> = emptyMap(),
        val hasHistory: Boolean = false,
    )

    private val search = MutableStateFlow("")

    private val observer = AnimeLoadObserver(
        scope = ioCoroutineScope,
        setError = { error -> mutableState.update { it.copy(loading = error == null, loadError = error) } },
    ) {
        // The DB query only knows the source title. Filter the observed rows so custom titles work too.
        val recent = getHistory.subscribe("", unfinishedManga = null, unfinishedChapter = null, nonLibraryEntries = null)
        combine(recent.onEmpty { emit(emptyList()) }, search) { items, query ->
            val days = items.filter {
                it.title.contains(query, ignoreCase = true) || it.ogTitle.contains(query, ignoreCase = true)
            }.groupBy { (it.readAt?.time ?: 0L).toLocalDate() }
            days to items.isNotEmpty()
        }.collect { (days, hasHistory) ->
            mutableState.update { it.copy(loading = false, days = days, hasHistory = hasHistory) }
        }
    }

    fun retry() = observer.retry()

    fun search(query: String?) {
        mutableState.update { it.copy(query = query) }
        search.value = query.orEmpty().trim()
    }

    fun resume(item: HistoryWithRelations) = launchAction {
        val id = resumeEpisode(nextEpisodes, item.mangaId, item.chapterId, item.read)
        play(item.mangaId, id)
    }

    fun remove(target: HistoryRemoval) = launchAction {
        remove(removeHistory, target)
        if (target == HistoryRemoval.All) notifyUser(MR.strings.clear_history_completed)
    }

    companion object {
        /** Resume unfinished episodes even when the user has since filtered them out. */
        internal suspend fun resumeEpisode(
            next: GetNextChapters,
            animeId: Long,
            episodeId: Long,
            seen: Boolean,
        ): Long {
            if (!seen) return episodeId
            val playlist = next.await(animeId, onlyUnread = false)
            val index = playlist.indexOfFirst { it.id == episodeId }
            if (index == -1) return episodeId
            return playlist.drop(index + 1).firstOrNull { !it.seen }?.id ?: episodeId
        }

        internal suspend fun remove(history: RemoveHistory, target: HistoryRemoval) {
            when (target) {
                HistoryRemoval.All -> check(history.awaitAll())
                is HistoryRemoval.Episode -> history.await(listOf(target.historyId))
                is HistoryRemoval.Series -> history.awaitManga(listOf(target.animeId))
            }
        }
    }
}
