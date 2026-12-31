package eu.kanade.tachiyomi.anime.ui.library

import dev.icerock.moko.resources.StringResource
import eu.kanade.domain.anime.interactor.AnimeDownloadOwner
import eu.kanade.domain.anime.interactor.GetAnimeDownloadOwners
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.animesource.model.SAnime
import exh.source.MERGED_SOURCE_ID
import tachiyomi.anime.domain.category.model.Category
import tachiyomi.anime.domain.library.model.LibraryDisplayMode
import tachiyomi.anime.domain.library.model.LibraryManga
import tachiyomi.anime.domain.library.model.LibrarySort
import tachiyomi.anime.domain.library.model.sort
import tachiyomi.anime.domain.library.service.LibraryPreferences
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.TriState
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import java.text.Collator
import kotlin.random.Random

internal enum class AnimeLibraryFilter(
    val label: StringResource,
    val preference: LibraryPreferences.() -> Preference<TriState>,
) {
    Downloaded(MR.strings.label_downloaded, { filterDownloaded() }),
    Unseen(AYMR.strings.action_filter_unseen, { filterUnread() }),
    Started(AYMR.strings.action_filter_started, { filterStarted() }),
    Bookmarked(MR.strings.action_filter_bookmarked, { filterBookmarked() }),
    Completed(MR.strings.completed, { filterCompleted() }),
    Tracked(MR.strings.action_filter_tracked, { filterTracking(0) }),
    CustomInterval(MR.strings.action_filter_interval_custom, { filterIntervalCustom() }),
}

internal data class AnimeLibraryItem(
    val entry: LibraryManga,
    val sourceName: String,
    val language: String,
    val downloads: Int = 0,
    val tracked: Boolean = false,
    val trackerScore: Double? = null,
) {
    val anime get() = entry.manga
    val id get() = entry.id

    fun matches(filter: AnimeLibraryFilter) = when (filter) {
        AnimeLibraryFilter.Downloaded -> downloads > 0 || anime.source == LocalAnimeSource.ID
        AnimeLibraryFilter.Unseen -> entry.unreadCount > 0
        AnimeLibraryFilter.Started -> entry.hasStarted || entry.lastRead > 0
        AnimeLibraryFilter.Bookmarked -> entry.hasBookmarks
        AnimeLibraryFilter.Completed -> anime.status == SAnime.COMPLETED.toLong()
        AnimeLibraryFilter.Tracked -> tracked
        AnimeLibraryFilter.CustomInterval -> anime.fetchInterval < 0
    }

    fun matches(query: String): Boolean {
        if (query.isBlank()) return true
        val fields = listOfNotNull(anime.title, anime.ogTitle, anime.author, anime.artist, sourceName, language)
        if (fields.any { it.contains(query, ignoreCase = true) }) return true
        return query.split(',').all { token ->
            val tag = token.trim()
            val exclude = tag.startsWith('-')
            val matches = anime.genre.orEmpty().any { it.contains(tag.removePrefix("-"), ignoreCase = true) }
            if (exclude) !matches else matches
        }
    }
}

internal data class AnimeLibraryOptions(
    val filters: Map<AnimeLibraryFilter, TriState> = emptyMap(),
    val showHidden: Boolean = false,
    val display: LibraryDisplayMode = LibraryDisplayMode.default,
    val sort: LibrarySort = LibrarySort.default,
    val perCategory: Boolean = false,
    val showEmpty: Boolean = false,
    val downloadedOnly: Boolean = false,
    val randomSeed: Int = 0,
    val tagOrder: List<String> = emptyList(),
) {
    val activeFilters = filters.filter { (filter, state) ->
        state != TriState.DISABLED && !(downloadedOnly && filter == AnimeLibraryFilter.Downloaded)
    }
    val filtered = downloadedOnly || activeFilters.isNotEmpty()
    val requiresDownloads = downloadedOnly || AnimeLibraryFilter.Downloaded in activeFilters

    fun requiresTracks(categories: List<Category>) = AnimeLibraryFilter.Tracked in activeFilters ||
        categories.any { (showHidden || !it.hidden) && sorting(it).type == LibrarySort.Type.TrackerMean }

    fun sorting(category: Category?): LibrarySort = if (category != null && perCategory) category.sort else sort
}

internal suspend fun GetAnimeDownloadOwners.libraryOwners(entries: List<LibraryManga>): Map<Long, List<AnimeDownloadOwner>> {
    val merged = mutableSetOf<Long>()
    val seasons = mutableSetOf<Long>()
    for (entry in entries) {
        when {
            entry.manga.source == LocalAnimeSource.ID -> continue
            entry.manga.source == MERGED_SOURCE_ID -> merged += entry.id
            entry.manga.fetchType == FetchType.Seasons -> seasons += entry.id
        }
    }
    val children = if (merged.isEmpty()) emptyMap() else awaitForMergedParents(merged)
    return if (seasons.isEmpty()) children else children + awaitForSeasonParents(seasons)
}

internal data class AnimeLibraryPage(val category: Category, val items: List<AnimeLibraryItem>)

internal fun libraryPages(
    categories: List<Category>,
    entries: List<AnimeLibraryItem>,
    options: AnimeLibraryOptions,
    query: String,
): List<AnimeLibraryPage> {
    val visible = categories.filter { options.showHidden || !it.hidden }.sortedBy { it.order }
    val buckets = visible.associate { it.id to mutableListOf<AnimeLibraryItem>() }
    val search = query.trim()
    var hasDefault = false
    for (item in entries) {
        val memberships = item.entry.categories.ifEmpty { listOf(Category.UNCATEGORIZED_ID) }
        if (Category.UNCATEGORIZED_ID in memberships) hasDefault = true
        if (options.downloadedOnly && !item.matches(AnimeLibraryFilter.Downloaded)) continue
        if (options.activeFilters.any { (key, state) -> item.matches(key) != (state == TriState.ENABLED_IS) }) continue
        if (!item.matches(search)) continue
        memberships.distinct().forEach { id -> buckets[id]?.add(item) }
    }
    val hideEmpty = !options.showEmpty && (search.isNotEmpty() || options.filtered)
    return visible.mapNotNull { category ->
        val rows = buckets.getValue(category.id)
        if (category.isSystemCategory && !hasDefault && (visible.size > 1 || entries.isNotEmpty())) return@mapNotNull null
        if (hideEmpty && rows.isEmpty()) return@mapNotNull null
        AnimeLibraryPage(category, sortLibrary(rows, options.sorting(category), options))
    }
}

private fun sortLibrary(
    items: List<AnimeLibraryItem>,
    sort: LibrarySort,
    options: AnimeLibraryOptions,
): List<AnimeLibraryItem> {
    if (sort.type == LibrarySort.Type.Random) return items.shuffled(Random(options.randomSeed))
    val collator = Collator.getInstance().apply { strength = Collator.SECONDARY }
    val titles = Comparator<AnimeLibraryItem> { a, b -> collator.compare(a.anime.title, b.anime.title) }
    val primary: Comparator<AnimeLibraryItem> = when (sort.type) {
        LibrarySort.Type.Alphabetical -> titles
        LibrarySort.Type.LastRead -> compareBy { it.entry.lastRead }
        LibrarySort.Type.LastUpdate -> compareBy { it.anime.lastUpdate }
        LibrarySort.Type.UnreadCount -> compareBy { it.entry.unreadCount }
        LibrarySort.Type.TotalChapters -> compareBy { it.entry.totalChapters }
        LibrarySort.Type.LatestChapter -> compareBy { it.entry.latestUpload }
        LibrarySort.Type.ChapterFetchDate -> compareBy { it.entry.chapterFetchedAt }
        LibrarySort.Type.DateAdded -> compareBy { it.anime.dateAdded }
        LibrarySort.Type.TrackerMean -> compareBy { it.trackerScore }
        LibrarySort.Type.AiringTime -> compareBy { it.anime.nextEpisodeAiringAt }
        LibrarySort.Type.TagList -> compareBy { item ->
            options.tagOrder.indexOfFirst { it in item.anime.genre.orEmpty() }.takeIf { it >= 0 } ?: Int.MAX_VALUE
        }
        LibrarySort.Type.Random -> error("Random order is applied before comparing items")
    }
    val order = if (sort.isAscending) primary else primary.reversed()
    // Keep finished entries and unknown air dates at the end in either direction.
    val sorted = when (sort.type) {
        LibrarySort.Type.UnreadCount -> compareBy<AnimeLibraryItem> { it.entry.unreadCount == 0L }.then(order)
        LibrarySort.Type.AiringTime -> compareBy<AnimeLibraryItem> { it.anime.nextEpisodeAiringAt == 0L }.then(order)
        else -> order
    }
    return items.sortedWith(sorted.then(titles).thenBy { it.id })
}
