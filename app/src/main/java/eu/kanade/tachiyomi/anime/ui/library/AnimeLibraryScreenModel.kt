package eu.kanade.tachiyomi.anime.ui.library

import eu.kanade.domain.anime.interactor.AnimeDownloadOwner
import eu.kanade.domain.anime.interactor.GetAnimeDownloadOwners
import eu.kanade.domain.anime.interactor.SetAnimeSeenStatus
import eu.kanade.domain.anime.interactor.UpdateAnime
import eu.kanade.domain.base.BasePreferences
import eu.kanade.presentation.util.ioCoroutineScope
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadManager
import eu.kanade.tachiyomi.anime.preferences.AnimeLibraryPreferences
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.anime.ui.detail.AnimeLoadObserver
import eu.kanade.tachiyomi.anime.ui.detail.AnimeStateScreenModel
import eu.kanade.tachiyomi.anime.ui.detail.animeDownloadCoordinator
import eu.kanade.tachiyomi.anime.ui.detail.animeRevisions
import eu.kanade.tachiyomi.anime.ui.detail.downloadsReady
import eu.kanade.tachiyomi.anime.ui.detail.throwOnError
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.data.download.index.DownloadIndexCoordinator
import eu.kanade.tachiyomi.data.download.index.IndexReadiness
import exh.source.MERGED_SOURCE_ID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEmpty
import kotlinx.coroutines.flow.update
import tachiyomi.anime.data.AnimeDatabaseHandler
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
import tachiyomi.anime.domain.track.model.Track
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
    private val owners: GetAnimeDownloadOwners = Injekt.get(),
    private val coordinator: DownloadIndexCoordinator? = animeDownloadCoordinator(),
) : AnimeStateScreenModel<AnimeLibraryScreenModel.State>(State()) {
    data class State(
        val loading: Boolean = true,
        val loadError: String? = null,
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
    private val filters = AnimeLibraryFilter.entries.associateWith { it.preference(preferences) }

    private val observer = AnimeLoadObserver(
        scope = ioCoroutineScope,
        setError = { error -> mutableState.update { it.copy(loading = error == null, loadError = error) } },
    ) {
        val options = observeOptions()
        val needsCounts = combine(
            filters.getValue(AnimeLibraryFilter.Downloaded).changes(),
            preferences.downloadBadge().changes(),
            base.downloadedOnly.changes(),
        ) { filter, badge, only -> only || badge || filter != TriState.DISABLED }.distinctUntilChanged()

        val rows = combine(
            getLibrary.subscribe().onEmpty { emit(emptyList()) },
            needsCounts,
        ) { entries, count -> entries to count }.flatMapLatest { (entries, count) ->
            flow {
                // A badge can arrive later. Filters must distinguish unknown from a verified zero.
                emit(Rows(entries))
                if (!count || entries.isEmpty()) return@flow
                val children = owners.libraryOwners(entries)
                val local = localCounts(entries, children)
                coordinator.animeRevisions().collect { index ->
                    when {
                        index.downloadsReady -> emit(Rows(entries, counts(entries, children, local)))
                        index?.readiness == IndexReadiness.FAILED -> emit(Rows(entries, error = index.failure?.localizedMessage ?: index.readiness.name))
                        else -> emit(Rows(entries))
                    }
                }
            }
        }
        val items = combine(rows, sources.catalogueSources, sources.isInitialized) { batch, _, _ -> batch }
            .mapLatest { batch ->
                val items = batch.entries.map { entry ->
                    currentCoroutineContext().ensureActive()
                    val source = sources.getOrStub(entry.manga.source)
                    AnimeLibraryItem(entry, source.name, source.lang, downloads = batch.counts?.get(entry.id) ?: 0)
                }
                batch to items
            }
        val settings = combine(categories.subscribe(), options) { all, settings -> all to settings }
            .flatMapLatest { (all, settings) ->
                flow {
                    if (settings.requiresTracks(all)) {
                        // Apply visibility changes even if the first tracker emission is delayed.
                        emit(Settings(all, settings, null))
                        getTracks.subscribe().collect { emit(Settings(all, settings, it)) }
                    } else {
                        emit(Settings(all, settings, emptyMap()))
                    }
                }
            }
        combine(items, settings, search) { (batch, rows), (all, settings, byAnime), query ->
            val waitingForDownloads = settings.requiresDownloads && batch.entries.isNotEmpty() && batch.counts == null
            val pending = waitingForDownloads || byAnime == null
            val error = batch.error.takeIf { waitingForDownloads }
            val entries = if (byAnime.isNullOrEmpty() || pending) {
                rows
            } else {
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
            State(
                loading = pending && error == null,
                loadError = error,
                pages = if (pending) emptyList() else libraryPages(all, entries, settings, query),
                categories = all,
                options = settings,
                libraryEmpty = entries.isEmpty(),
            )
        }.collect { result ->
            mutableState.update { previous ->
                if (result.loading) {
                    return@update result.copy(
                        selection = previous.selection,
                        activeCategoryId = previous.activeCategoryId,
                        query = previous.query,
                    )
                }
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

    fun retry() = observer.retry()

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

    private data class Settings(
        val categories: List<Category>,
        val options: AnimeLibraryOptions,
        val tracks: Map<Long, List<Track>>?,
    )

    private data class Rows(
        val entries: List<LibraryManga>,
        val counts: Map<Long, Int>? = null,
        val error: String? = null,
    )

    private suspend fun localCounts(
        entries: List<LibraryManga>,
        children: Map<Long, List<AnimeDownloadOwner>>,
    ): Map<Long, Int> {
        val local = entries.filter { it.manga.source == LocalAnimeSource.ID }
            .associateTo(mutableMapOf()) { it.id to it.totalChapters.toInt() }
        // A local member of a merge need not itself be a favorite. Count its DB episodes in
        // batches once per library emission, without listing local folders on index revisions.
        val missing = children.values.asSequence().flatten()
            .filter { it.source == LocalAnimeSource.ID && it.id !in local }.map { it.id }.distinct()
        for (ids in missing.chunked(500)) {
            val episodes = Injekt.get<AnimeDatabaseHandler>().awaitList { ehQueries.getEpisodesByAnimeIds(ids) }
            local.putAll(episodes.groupingBy { it.anime_id }.eachCount())
        }
        return local
    }

    private suspend fun counts(
        entries: List<LibraryManga>,
        children: Map<Long, List<AnimeDownloadOwner>>,
        local: Map<Long, Int>,
    ): Map<Long, Int> {
        val cached = mutableMapOf<Long, Int>()
        return entries.associate { entry ->
            currentCoroutineContext().ensureActive()
            val anime = entry.manga
            val count = when {
                anime.source == LocalAnimeSource.ID -> entry.totalChapters.toInt()
                anime.source == MERGED_SOURCE_ID || anime.fetchType == FetchType.Seasons ->
                    children[entry.id].orEmpty().sumOf { owner ->
                        cached.getOrPut(owner.id) {
                            // The manager's count API only needs the physical identity for remote entries.
                            if (owner.source == LocalAnimeSource.ID) {
                                local[owner.id] ?: 0
                            } else {
                                downloads.getDownloadCount(Anime.create().copy(id = owner.id, source = owner.source, ogTitle = owner.ogTitle))
                            }
                        }
                    }
                else -> cached.getOrPut(entry.id) { downloads.getDownloadCount(anime) }
            }
            entry.id to count
        }
    }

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
            play(title.id, next.id)
            return@launchAction
        }
        notifyUser(AYMR.strings.no_episodes_error)
    }
}

internal fun editedCategories(existing: Collection<Long>, changes: Map<Long, Boolean>): List<Long> {
    return (existing.toSet() + changes.filterValues { it }.keys)
        .filter { it != Category.UNCATEGORIZED_ID && changes[it] != false }
}
