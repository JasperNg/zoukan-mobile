package eu.kanade.tachiyomi.anime.ui.library

import eu.kanade.domain.anime.interactor.SetAnimeSeenStatus
import eu.kanade.domain.anime.interactor.UpdateAnime
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadManager
import eu.kanade.tachiyomi.anime.preferences.AnimeLibraryPreferences
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.anime.ui.detail.AnimeEvent
import eu.kanade.tachiyomi.anime.ui.detail.AnimeStateScreenModel
import eu.kanade.tachiyomi.anime.ui.detail.throwOnError
import eu.kanade.tachiyomi.animesource.model.FetchType
import exh.source.MERGED_SOURCE_ID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEmpty
import kotlinx.coroutines.flow.update
import tachiyomi.anime.domain.anime.interactor.GetAnime
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.category.interactor.GetCategories
import tachiyomi.anime.domain.category.interactor.SetMangaCategories
import tachiyomi.anime.domain.category.interactor.SetSortModeForCategory
import tachiyomi.anime.domain.category.model.Category
import tachiyomi.anime.domain.chapter.interactor.GetMergedChaptersByMangaId
import tachiyomi.anime.domain.episode.interactor.GetEpisodesByAnimeId
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.history.interactor.GetNextChapters
import tachiyomi.anime.domain.library.model.LibraryManga
import tachiyomi.anime.domain.library.model.LibrarySort
import tachiyomi.anime.domain.manga.interactor.GetLibraryManga
import tachiyomi.anime.domain.manga.interactor.GetMergedMangaById
import tachiyomi.anime.domain.manga.model.AnimeUpdate
import tachiyomi.anime.domain.season.interactor.GetAnimeSeasonsByParentId
import tachiyomi.anime.domain.track.interactor.GetTracksPerManga
import tachiyomi.core.common.preference.TriState
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal class AnimeLibraryScreenModel(
    getLibrary: GetLibraryManga = Injekt.get(),
    getTracks: GetTracksPerManga = Injekt.get(),
    private val categories: GetCategories = Injekt.get(),
    private val setCategories: SetMangaCategories = Injekt.get(),
    private val sortMode: SetSortModeForCategory = Injekt.get(),
    private val sources: AnimeSourceManager = Injekt.get(),
    private val downloads: AnimeDownloadManager = Injekt.get(),
    private val getAnime: GetAnime = Injekt.get(),
    private val getEpisodes: GetEpisodesByAnimeId = Injekt.get(),
    private val getSeasons: GetAnimeSeasonsByParentId = Injekt.get(),
    private val getMerged: GetMergedMangaById = Injekt.get(),
    private val getMergedEpisodes: GetMergedChaptersByMangaId = Injekt.get(),
    private val nextEpisodes: GetNextChapters = Injekt.get(),
    private val seenStatus: SetAnimeSeenStatus = Injekt.get(),
    private val updateAnime: UpdateAnime = Injekt.get(),
    private val base: BasePreferences = Injekt.get(),
    val preferences: AnimeLibraryPreferences = Injekt.get(),
) : AnimeStateScreenModel<AnimeLibraryScreenModel.State>(State()) {
    data class State(
        val loading: Boolean = true,
        val pages: List<AnimeLibraryPage> = emptyList(),
        val categories: List<Category> = emptyList(),
        val options: AnimeLibraryOptions = AnimeLibraryOptions(),
        val query: String? = null,
        val selection: Set<Long> = emptySet(),
        val activeCategoryId: Long? = null,
        val libraryEmpty: Boolean = true,
    ) {
        val selectableCategories get() = categories.filter { !it.isSystemCategory && (options.showHidden || !it.hidden) }
            .sortedBy { it.order }
        val selected get() = pages.flatMap { it.items }.filter { it.id in selection }.distinctBy { it.id }
        val current get() = pages.find { it.category.id == activeCategoryId } ?: pages.firstOrNull()
    }

    private val search = MutableStateFlow("")
    private val refreshes = MutableStateFlow(0)
    private val filters = AnimeLibraryFilter.entries.associateWith { it.preference(preferences) }

    init {
        launchAction(onError = { mutableState.update { it.copy(loading = false) } }) {
            val options = observeOptions()
            val needsCounts = combine(
                filters.getValue(AnimeLibraryFilter.Downloaded).changes(),
                preferences.downloadBadge().changes(),
                base.downloadedOnly.changes(),
            ) { filter, badge, only -> only || badge || filter != TriState.DISABLED }.distinctUntilChanged()

            // Storage-provider calls run on IO, independently of search and sort changes.
            val items = combine(
                getLibrary.subscribe().onEmpty { emit(emptyList()) },
                sources.catalogueSources,
                needsCounts,
                downloads.queueState,
                refreshes,
            ) { entries, _, count, _, _ -> entries to count }
                .mapLatest { (entries, count) ->
                    entries.map { entry ->
                        currentCoroutineContext().ensureActive()
                        val source = sources.getOrStub(entry.manga.source)
                        AnimeLibraryItem(
                            entry = entry,
                            sourceName = source.name,
                            language = source.lang,
                            downloads = if (count) downloadCount(entry) else 0,
                        )
                    }
                }
            val trackedItems = combine(items, getTracks.subscribe()) { rows, byAnime ->
                rows.map { row ->
                    val tracks = byAnime[row.id].orEmpty()
                    if (tracks.isEmpty()) {
                        row
                    } else {
                        val scores = tracks.map { it.score }.filter { it > 0 }
                        row.copy(tracked = true, trackerScore = scores.takeIf { it.isNotEmpty() }?.average())
                    }
                }
            }
            combine(trackedItems, categories.subscribe(), options, search) { entries, all, settings, query ->
                State(
                    loading = false,
                    pages = libraryPages(all, entries, settings, query),
                    categories = all,
                    options = settings,
                    libraryEmpty = entries.isEmpty(),
                )
            }.collect { result ->
                mutableState.update { previous ->
                    val active = result.pages.find { it.category.id == previous.activeCategoryId }
                        ?: result.pages.getOrNull(preferences.lastUsedCategory().get())
                        ?: result.pages.firstOrNull()
                    val visible = result.pages.flatMapTo(hashSetOf()) { page -> page.items.map { it.id } }
                    result.copy(
                        activeCategoryId = active?.category?.id,
                        query = previous.query,
                        selection = previous.selection.intersect(visible),
                    )
                }
            }
        }
    }

    private fun observeOptions() = with(preferences) {
        val controls = filters.values + listOf(
            displayMode(),
            sortingMode(),
            showHiddenCategories(),
            categorizedDisplaySettings(),
            showEmptyCategoriesSearch(),
            base.downloadedOnly,
            randomSortSeed(),
            sortTagsForLibrary(),
        )
        combine(controls.map { it.changes().map { Unit } }) {
            AnimeLibraryOptions(
                filters = filters.mapValues { it.value.get() },
                showHidden = showHiddenCategories().get(),
                display = displayMode().get(),
                sort = sortingMode().get(),
                perCategory = categorizedDisplaySettings().get(),
                showEmpty = showEmptyCategoriesSearch().get(),
                downloadedOnly = base.downloadedOnly.get(),
                randomSeed = randomSortSeed().get(),
                tagOrder = sortTagsForLibrary().get().toList(),
            )
        }.distinctUntilChanged()
    }

    private suspend fun downloadCount(entry: LibraryManga): Int = when {
        entry.manga.source == LocalAnimeSource.ID -> entry.totalChapters.toInt()
        entry.manga.source == MERGED_SOURCE_ID -> getMerged.await(entry.id).sumOf { downloads.getDownloadCount(it) }
        entry.manga.fetchType == FetchType.Seasons -> getSeasons.await(entry.id).sumOf { downloads.getDownloadCount(it.anime) }
        else -> downloads.getDownloadCount(entry.manga)
    }

    fun invalidateDownloads() = refreshes.update { it + 1 }

    fun search(query: String?) {
        mutableState.update { it.copy(query = query) }
        search.value = query.orEmpty()
    }

    fun setCategory(id: Long) {
        val snapshot = state.value
        val index = snapshot.pages.indexOfFirst { it.category.id == id }
        if (index < 0 || snapshot.activeCategoryId == id) return
        if (snapshot.query.isNullOrBlank()) preferences.lastUsedCategory().set(index)
        mutableState.update { it.copy(activeCategoryId = id) }
    }

    fun setFilter(filter: AnimeLibraryFilter, value: TriState) = filters.getValue(filter).set(value)

    fun clearFilters() = filters.values.forEach { it.set(TriState.DISABLED) }

    fun sort(type: LibrarySort.Type) = launchAction {
        val category = state.value.current?.category
        val sort = state.value.options.sorting(category)
        val direction = if (sort.type == type && sort.isAscending) {
            LibrarySort.Direction.Descending
        } else {
            LibrarySort.Direction.Ascending
        }
        sortMode.await(category, type, direction)
    }

    fun toggle(id: Long) {
        mutableState.update { it.copy(selection = if (id in it.selection) it.selection - id else it.selection + id) }
    }

    fun selectAll() {
        mutableState.update { state ->
            state.copy(selection = state.selection + state.current?.items.orEmpty().map { it.id })
        }
    }

    fun clearSelection() {
        mutableState.update { it.copy(selection = emptySet()) }
    }

    fun changeCategories(changes: Map<Long, Boolean>) = withSelection { selected ->
        for (item in selected) {
            val current = categories.await(item.id).map { it.id }
            setCategories.await(item.id, editedCategories(current, changes))
        }
    }

    fun markSeen(seen: Boolean) = withSelection { selected ->
        for (anime in episodeOwners(selected)) {
            val episodes = episodesOf(anime)
            seenStatus.await(seen, *episodes.toTypedArray()).throwOnError()
        }
        invalidateDownloads()
    }

    fun downloadUnseen() = withSelection { selected ->
        var added = false
        for (anime in episodeOwners(selected)) {
            val unseen = episodesOf(anime).filterNot { it.seen }
            for ((id, episodes) in unseen.groupBy { it.animeId }) {
                val owner = if (id == anime.id) anime else getAnime.await(id) ?: continue
                if (downloads.enqueue(owner, episodes, autoStart = false)) added = true
            }
        }
        if (added) downloads.startDownloads() else notifyUser(AYMR.strings.no_episodes_error)
    }

    fun remove() = withSelection { selected ->
        check(updateAnime.awaitAll(selected.map { AnimeUpdate(id = it.id, favorite = false, dateAdded = 0L) }))
    }

    private fun withSelection(action: suspend (List<AnimeLibraryItem>) -> Unit) {
        val selected = state.value.selected
        if (selected.isEmpty()) return
        clearSelection()
        launchAction { action(selected) }
    }

    private suspend fun episodeOwners(selected: List<AnimeLibraryItem>) =
        selected.flatMap { seasonsOrSelf(it.anime) }.distinctBy { it.id }

    private suspend fun seasonsOrSelf(anime: Anime) = if (anime.fetchType == FetchType.Seasons) {
        getSeasons.await(anime.id).sortedBy { it.anime.seasonNumber }.map { it.anime }
    } else {
        listOf(anime)
    }

    private suspend fun episodesOf(anime: Anime): List<Episode> = if (anime.source == MERGED_SOURCE_ID) {
        getMergedEpisodes.await(anime.id, dedupe = false)
    } else {
        getEpisodes.await(anime.id)
    }

    fun resume(anime: Anime) = launchAction {
        val titles = seasonsOrSelf(anime)
        for (title in titles) {
            val episodes = nextEpisodes.await(title.id)
            val available = if (base.downloadedOnly.get()) {
                val owners = if (title.source == MERGED_SOURCE_ID) getMerged.await(title.id).associateBy { it.id } else emptyMap()
                episodes.filter {
                    val owner = owners[it.animeId] ?: title
                    downloads.isEpisodeDownloaded(it.name, it.scanlator, owner.ogTitle, owner.source)
                }
            } else {
                episodes
            }
            val next = available.firstOrNull { it.lastSecondSeen > 0 } ?: available.firstOrNull() ?: continue
            emit(AnimeEvent.Play(title.id, next.id))
            return@launchAction
        }
        notifyUser(AYMR.strings.no_episodes_error)
    }
}

internal fun editedCategories(existing: Collection<Long>, changes: Map<Long, Boolean>): List<Long> {
    return (existing.toSet() + changes.filterValues { it }.keys)
        .filter { it != Category.UNCATEGORIZED_ID && changes[it] != false }
}
