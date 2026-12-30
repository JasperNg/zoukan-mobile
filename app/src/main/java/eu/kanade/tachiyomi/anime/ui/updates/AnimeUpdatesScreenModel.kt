package eu.kanade.tachiyomi.anime.ui.updates

import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.presentation.util.ioCoroutineScope
import eu.kanade.tachiyomi.anime.data.download.model.AnimeDownload
import eu.kanade.tachiyomi.anime.preferences.AnimeLibraryPreferences
import eu.kanade.tachiyomi.anime.ui.detail.AnimeLoadObserver
import eu.kanade.tachiyomi.anime.ui.detail.AnimeStateScreenModel
import eu.kanade.tachiyomi.anime.ui.detail.EpisodeActions
import eu.kanade.tachiyomi.anime.ui.detail.EpisodeBatchAction
import exh.source.MERGED_SOURCE_ID
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEmpty
import kotlinx.coroutines.flow.update
import tachiyomi.anime.domain.anime.interactor.GetAnime
import tachiyomi.anime.domain.episode.interactor.GetEpisode
import tachiyomi.anime.domain.updates.interactor.GetUpdates
import tachiyomi.anime.domain.updates.model.UpdatesWithRelations
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

internal class AnimeUpdatesScreenModel(
    getUpdates: GetUpdates = Injekt.get(),
    private val actions: EpisodeActions = EpisodeActions(),
    private val getEpisode: GetEpisode = Injekt.get(),
    private val getAnime: GetAnime = Injekt.get(),
    private val preferences: AnimeLibraryPreferences = Injekt.get(),
) : AnimeStateScreenModel<AnimeUpdatesScreenModel.State>(State()) {
    data class State(
        val loading: Boolean = true,
        val loadError: String? = null,
        val days: Map<LocalDate, List<Group>> = emptyMap(),
        val queue: Map<Long, AnimeDownload> = emptyMap(),
        val downloaded: Set<Long> = emptySet(),
        val expanded: Set<String> = emptySet(),
    )

    data class Group(val date: LocalDate, val animeId: Long, val episodes: List<UpdatesWithRelations>) {
        val key = "${date.toEpochDay()}-$animeId"
    }

    private val observer = AnimeLoadObserver(
        scope = ioCoroutineScope,
        setError = { error -> mutableState.update { it.copy(loading = error == null, loadError = error) } },
    ) {
        // The SQL limit is on upload date. Include undated releases and use fetch time for recency.
        val cutoff = ZonedDateTime.now().minusMonths(3).toInstant().toEpochMilli()
        val updates = getUpdates.subscribe(
            instant = Instant.ofEpochMilli(Long.MIN_VALUE),
            unread = null,
            started = null,
            bookmarked = null,
            hideExcludedScanlators = false,
        ).onEmpty { emit(emptyList()) }
        combine(updates, actions.queue) { items, queue ->
            val recent = items.filter { it.dateFetch >= cutoff }
            val downloaded = recent.filter { isDownloaded(it) }.mapTo(mutableSetOf()) { it.episodeId }
            State(loading = false, days = groupUpdates(recent), queue = queue, downloaded = downloaded)
        }.collect { result ->
            mutableState.update { result.copy(expanded = it.expanded) }
        }
    }

    fun retry() = observer.retry()

    private suspend fun isDownloaded(update: UpdatesWithRelations): Boolean {
        if (update.sourceId != MERGED_SOURCE_ID) {
            return actions.isDownloaded(update.ogMangaTitle, update.sourceId, update.chapterName, update.scanlator)
        }
        val episode = getEpisode.await(update.episodeId) ?: return false
        val owner = getAnime.await(episode.animeId) ?: return false
        return actions.isDownloaded(owner, episode)
    }

    fun shown() {
        preferences.newUpdatesCount().set(0)
        actions.invalidate()
    }

    fun toggleGroup(key: String) {
        mutableState.update {
            it.copy(expanded = if (key in it.expanded) it.expanded - key else it.expanded + key)
        }
    }

    fun applySelection(ids: Set<Long>, action: EpisodeBatchAction) = launchAction {
        if (!actions.applySelection(ids, action)) notifyUser(MR.strings.update_check_notification_download_error)
    }

    fun toggleSeen(id: Long) = launchAction { actions.toggleSeen(id) }

    fun download(id: Long, action: ChapterDownloadAction) = launchAction {
        if (!actions.download(id, action)) notifyUser(MR.strings.update_check_notification_download_error)
    }

    companion object {
        internal fun groupUpdates(
            items: List<UpdatesWithRelations>,
            zone: ZoneId = ZoneId.systemDefault(),
        ): Map<LocalDate, List<Group>> = items
            .sortedByDescending { it.dateFetch }
            .distinctBy { it.animeId to it.episodeId }
            .groupBy { Instant.ofEpochMilli(it.dateFetch).atZone(zone).toLocalDate() }
            .mapValues { (day, updates) ->
                updates.groupBy { it.animeId }.map { (animeId, episodes) ->
                    // Anikku's leader is the oldest unseen release, or the most recent seen one.
                    val (unseen, seen) = episodes.partition { !it.read }
                    Group(day, animeId, unseen.sortedBy { it.dateFetch } + seen)
                }
            }
    }
}
