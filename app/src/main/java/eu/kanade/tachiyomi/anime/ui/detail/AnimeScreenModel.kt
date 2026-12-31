package eu.kanade.tachiyomi.anime.ui.detail

import eu.kanade.domain.anime.interactor.UpdateAnime
import eu.kanade.domain.base.BasePreferences
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.tachiyomi.anime.preferences.AnimeLibraryPreferences
import eu.kanade.tachiyomi.anime.ui.library.editedCategories
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.data.download.index.DownloadIndexCoordinator
import eu.kanade.tachiyomi.data.download.index.IndexReadiness
import exh.source.MERGED_SOURCE_ID
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onEmpty
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import mihon.anime.domain.manga.model.toDomainManga
import tachiyomi.anime.domain.anime.interactor.GetAnime
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.anime.model.NoSeasonsException
import tachiyomi.anime.domain.category.interactor.GetCategories
import tachiyomi.anime.domain.category.interactor.SetMangaCategories
import tachiyomi.anime.domain.category.model.Category
import tachiyomi.anime.domain.chapter.interactor.SetMangaDefaultChapterFlags
import tachiyomi.anime.domain.episode.interactor.UpdateEpisode
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.episode.model.EpisodeUpdate
import tachiyomi.anime.domain.episode.model.NoEpisodesException
import tachiyomi.anime.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.anime.domain.manga.interactor.SetMangaChapterFlags
import tachiyomi.anime.domain.manga.interactor.UpdateMergedSettings
import tachiyomi.anime.domain.manga.model.AnimeUpdate
import tachiyomi.anime.domain.manga.model.MergeMangaSettingsUpdate
import tachiyomi.anime.domain.manga.model.MergedMangaReference
import tachiyomi.anime.domain.season.interactor.SetAnimeDefaultSeasonFlags
import tachiyomi.anime.domain.source.model.SourceNotInstalledException
import tachiyomi.anime.domain.track.interactor.GetTracks
import tachiyomi.anime.domain.track.model.Track
import tachiyomi.core.common.preference.TriState
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.i18n.sy.SYMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal class AnimeScreenModel(
    private val animeId: Long,
    private val source: AnimeDetailSource = AnimeDetailSource(),
    private val getAnime: GetAnime = Injekt.get(),
    private val getCategories: GetCategories = Injekt.get(),
    private val setCategories: SetMangaCategories = Injekt.get(),
    private val getTracks: GetTracks = Injekt.get(),
    private val updateAnime: UpdateAnime = Injekt.get(),
    private val updateEpisode: UpdateEpisode = Injekt.get(),
    private val updateMerged: UpdateMergedSettings = Injekt.get(),
    private val episodeFlags: SetMangaChapterFlags = Injekt.get(),
    private val defaultEpisodes: SetMangaDefaultChapterFlags = Injekt.get(),
    private val defaultSeasons: SetAnimeDefaultSeasonFlags = Injekt.get(),
    private val preferences: AnimeLibraryPreferences = Injekt.get(),
    private val base: BasePreferences = Injekt.get(),
    private val actions: EpisodeActions = EpisodeActions(),
    edits: AnimeEdits? = null,
    private val coordinator: DownloadIndexCoordinator? = animeDownloadCoordinator(),
    private val networkToLocal: NetworkToLocalManga = Injekt.get(),
) : AnimeStateScreenModel<AnimeScreenModel.State>(State()) {
    data class State(
        val loading: Boolean = true,
        val refreshing: Boolean = false,
        val listError: Boolean = false,
        val observationFailed: Boolean = false,
        val details: AnimeDetails? = null,
        val tracks: List<Track> = emptyList(),
        val categories: List<Category> = emptyList(),
        val memberships: List<Long> = emptyList(),
        val canSuggest: Boolean = false,
    )

    private val edits by lazy { edits ?: AnimeEdits() }
    private val refreshLock = Mutex()
    private val editLock = Mutex()

    init {
        load()
        launchAction {
            val info = state.mapNotNull { it.details?.data?.infoAnime }.distinctUntilChanged()
            combine(info, source.sources.catalogueSources, source.sources.isInitialized) { anime, _, _ -> anime }
                .collectLatest { anime ->
                    val provider = source.sources.getOrStub(anime.source)
                    val url = source.url(anime)
                    mutableState.update { current ->
                        val details = current.details
                        if (details?.data?.infoAnime != anime) return@update current
                        current.copy(
                            details = details.copy(sourceName = provider.name, webUrl = url),
                            canSuggest = provider is AnimeCatalogueSource,
                        )
                    }
                }
        }
        launchAction {
            getTracks.subscribe(animeId).collect { tracks ->
                mutableState.update { it.copy(tracks = tracks) }
            }
        }
        launchAction {
            combine(
                getCategories.subscribe(),
                getCategories.subscribe(animeId),
                preferences.showHiddenCategories().changes(),
            ) { categories, selected, showHidden ->
                categories.filter { !it.isSystemCategory && (showHidden || !it.hidden) } to selected.map { it.id }
            }.collect { (categories, selected) ->
                mutableState.update { it.copy(categories = categories, memberships = selected) }
            }
        }
    }

    fun load() = launchAction {
        mutableState.update { it.copy(loading = true, listError = false, observationFailed = false) }
        try {
            coroutineScope {
                val titles = getAnime.subscribe(animeId)
                    .onEmpty { error("Missing anime $animeId") }
                    .shareIn(this, SharingStarted.Lazily, replay = 1)
                val initial = titles.first()
                val header = AnimeDetailData(initial, emptyList(), emptyList())
                publish(header, base.downloadedOnly.get(), emptySet(), pending = true)
                launch {
                    actions.queue.collect { queue ->
                        mutableState.update { it.copy(details = it.details?.copy(queue = queue)) }
                    }
                }
                if (!initial.favorite && !initial.initialized) {
                    defaultEpisodes.await(initial)
                    defaultSeasons.await(initial)
                }
                var first = true
                combine(
                    source.observe(initial, titles),
                    base.downloadedOnly.changes(),
                    coordinator.animeRevisions(),
                ) { data, only, index -> Triple(data, only, index) }.collectLatest { (data, only, index) ->
                    val filtered = !data.isSeasons && data.episodes.isNotEmpty() && data.anime.needsDownloads(only)
                    if (first || !index.downloadsReady || (filtered && state.value.details?.filtered != true)) {
                        publish(data, only, emptySet(), pending = filtered, failed = filtered && index?.readiness == IndexReadiness.FAILED)
                    }
                    if (first) {
                        first = false
                        if (!data.anime.initialized || data.empty) refresh(manual = false)
                    }
                    if (index.downloadsReady) {
                        val downloaded = data.episodes.mapNotNullTo(hashSetOf()) {
                            currentCoroutineContext().ensureActive()
                            if (actions.isDownloaded(data.owner(it), it)) it.id else null
                        }
                        currentCoroutineContext().ensureActive()
                        publish(data, only, downloaded, pending = false)
                    }
                }
            }
        } catch (error: Throwable) {
            error.rethrowIfFatal()
            mutableState.update { it.copy(listError = true, observationFailed = true) }
            throw error
        } finally {
            mutableState.update { it.copy(loading = false) }
        }
    }

    private fun publish(data: AnimeDetailData, only: Boolean, downloaded: Set<Long>, pending: Boolean, failed: Boolean = false) {
        val episodes = if (pending) emptyList() else visibleEpisodes(data.anime, data.episodes, downloaded, only)
        mutableState.update { current ->
            val previous = current.details
            val metadata = previous?.takeIf { it.data.infoAnime == data.infoAnime }
            current.copy(
                loading = false,
                listError = failed,
                canSuggest = metadata != null && current.canSuggest,
                details = AnimeDetails(
                    data = data,
                    sourceName = metadata?.sourceName.orEmpty(),
                    webUrl = metadata?.webUrl,
                    episodes = episodes,
                    downloaded = downloaded,
                    queue = previous?.queue.orEmpty(),
                    downloadedOnly = only,
                    listPending = pending,
                ),
            )
        }
    }

    fun refresh(manual: Boolean = true) = launchAction {
        val data = state.value.details?.data ?: return@launchAction
        if (!refreshLock.tryLock()) return@launchAction
        try {
            mutableState.update { it.copy(refreshing = true) }
            source.refresh(data, manual)
        } catch (_: NoEpisodesException) {
            notifyUser(AYMR.strings.no_episodes_error)
        } catch (_: NoSeasonsException) {
            notifyUser(AYMR.strings.no_seasons_error)
        } catch (_: SourceNotInstalledException) {
            notifyUser(SYMR.strings.could_not_find_entry)
        } finally {
            mutableState.update { it.copy(refreshing = false) }
            refreshLock.unlock()
        }
    }

    /** A null result opens the picker. Unlisted hidden memberships are left intact. */
    fun defaultCategoryChanges(): Map<Long, Boolean>? {
        val visible = state.value.categories
        val defaultId = preferences.defaultCategory().get().toLong()
        if (visible.isEmpty()) return emptyMap()
        if (defaultId != Category.UNCATEGORIZED_ID && visible.none { it.id == defaultId }) return null
        return visible.associate { it.id to (it.id == defaultId) }
    }

    fun favorite(favorite: Boolean, changes: Map<Long, Boolean> = emptyMap()) = launchAction {
        editLock.withLock {
            val current = requireNotNull(getAnime.await(animeId))
            if (favorite && changes.isNotEmpty()) {
                val existing = getCategories.await(animeId).map { it.id }
                setCategories.await(animeId, editedCategories(existing, changes))
            }
            if (current.favorite != favorite) {
                val added = if (favorite) System.currentTimeMillis() else 0L
                check(updateAnime.await(AnimeUpdate(id = animeId, favorite = favorite, dateAdded = added)))
            }
        }
    }

    fun saveInfo(draft: AnimeInfoDraft?) = launchAction {
        editLock.withLock {
            val anime = requireNotNull(getAnime.await(animeId))
            if (anime.favorite) edits.saveInfo(anime, draft) else notifyUser(MR.strings.notification_first_add_to_library)
        }
    }

    fun saveNotes(notes: String) = launchAction { edits.saveNotes(animeId, notes) }

    fun applySelection(ids: Set<Long>, action: EpisodeBatchAction) = launchAction {
        if (!actions.applySelection(ids, action)) notifyUser(MR.strings.update_check_notification_download_error)
    }

    fun toggleSeen(id: Long) = launchAction { actions.toggleSeen(id) }

    fun toggleBookmark(episode: Episode) = launchAction {
        updateEpisode.await(EpisodeUpdate(id = episode.id, bookmark = !episode.bookmark))
    }

    fun toggleFiller(episode: Episode) = launchAction {
        updateEpisode.await(EpisodeUpdate(id = episode.id, fillermark = !episode.fillermark))
    }

    fun download(episodeId: Long, action: ChapterDownloadAction) = launchAction {
        if (!actions.download(episodeId, action)) notifyUser(MR.strings.update_check_notification_download_error)
    }

    fun filter(filter: EpisodeFilter, state: TriState) = editFlags { anime ->
        val value = filter.flag(state)
        when (filter) {
            EpisodeFilter.Unseen -> awaitSetUnreadFilter(anime, value)
            EpisodeFilter.Downloaded -> awaitSetDownloadedFilter(anime, value)
            EpisodeFilter.Bookmarked -> awaitSetBookmarkFilter(anime, value)
            EpisodeFilter.Filler -> awaitSetFillermarkFilter(anime, value)
        }
    }

    fun sort(mode: Long) = editFlags { awaitSetSortingModeOrFlipOrder(it, mode) }

    fun display(mode: Long) = editFlags { awaitSetDisplayMode(it, mode) }

    fun togglePreviews() = editFlags {
        awaitShowEpisodePreviews(it, if (it.showPreviews()) Anime.EPISODE_SHOW_NOT_PREVIEWS else Anime.EPISODE_SHOW_PREVIEWS)
    }

    fun toggleSummaries() = editFlags {
        awaitShowEpisodeSummaries(it, if (it.showSummaries()) Anime.EPISODE_SHOW_NOT_SUMMARIES else Anime.EPISODE_SHOW_SUMMARIES)
    }

    fun resetFlags() = launchAction {
        editLock.withLock { defaultEpisodes.await(requireNotNull(getAnime.await(animeId))) }
    }

    private fun editFlags(change: suspend SetMangaChapterFlags.(Anime) -> Boolean) = launchAction {
        editLock.withLock {
            val latest = requireNotNull(getAnime.await(animeId))
            check(episodeFlags.change(latest))
        }
    }

    fun openSuggestion(suggestion: AnimeSuggestion) = launchAction {
        val remote = suggestion.remote ?: return@launchAction
        val local = networkToLocal(remote.toDomainManga(suggestion.sourceId), updateInfo = false)
        emit(AnimeEvent.Open(local.id, fromSource = true))
    }

    fun saveMergeSettings(references: List<MergedMangaReference>) = launchAction {
        val data = state.value.details?.data ?: return@launchAction
        check(data.isMerged && references.all { it.mergeId == animeId })
        val values = references.map {
            MergeMangaSettingsUpdate(
                id = it.id,
                isInfoManga = it.isInfoManga,
                getChapterUpdates = it.getChapterUpdates,
                chapterPriority = it.chapterPriority,
                downloadChapters = it.downloadEpisodes,
                chapterSortMode = it.chapterSortMode,
            )
        }
        check(updateMerged.awaitAll(values))
        if (references.any { it.animeSourceId != MERGED_SOURCE_ID && it.isInfoManga }) refresh()
    }
}
