package eu.kanade.presentation.anime.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.anime.components.AnimeBadges
import eu.kanade.presentation.anime.components.AnimeEmpty
import eu.kanade.presentation.anime.components.AnimeLibraryEntry
import eu.kanade.presentation.anime.components.AnimeLoadError
import eu.kanade.presentation.library.components.CommonMangaItemDefaults
import eu.kanade.tachiyomi.anime.preferences.AnimeLibraryPreferences
import eu.kanade.tachiyomi.anime.ui.library.AnimeLibraryItem
import eu.kanade.tachiyomi.anime.ui.library.AnimeLibraryScreenModel
import kotlinx.coroutines.launch
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.library.model.LibraryDisplayMode
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.FastScrollLazyVerticalGrid
import tachiyomi.presentation.core.components.ListGroupHeader
import tachiyomi.presentation.core.components.material.PullRefresh
import tachiyomi.presentation.core.components.material.TabText
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.collectAsState

@Composable
internal fun AnimeLibraryContent(
    state: AnimeLibraryScreenModel.State,
    preferences: AnimeLibraryPreferences,
    padding: PaddingValues,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onCategory: (Long) -> Unit,
    onClick: (Long) -> Unit,
    onLongClick: (Long) -> Unit,
    onResume: (Anime) -> Unit,
    onGlobalSearch: (String) -> Unit,
    onResetFilters: () -> Unit,
    onShowHidden: () -> Unit,
) {
    if (state.loadError != null && state.pages.isEmpty()) {
        AnimeLoadError(state.loadError, onRetry, Modifier.padding(padding))
        return
    }
    if (state.loading) {
        LoadingScreen()
        return
    }

    val pages = state.pages
    val scope = rememberCoroutineScope()
    val pageIndex = pages.indexOfFirst { it.category.id == state.activeCategoryId }.coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = pageIndex) { pages.size }
    val ids = pages.map { it.category.id }
    LaunchedEffect(ids) {
        if (pages.isNotEmpty() && pager.currentPage != pageIndex) pager.scrollToPage(pageIndex)
    }
    LaunchedEffect(pager.settledPage, ids) {
        pages.getOrNull(pager.settledPage)?.let { onCategory(it.category.id) }
    }

    val tabs by preferences.categoryTabs().collectAsState()
    val showCount by preferences.categoryNumberOfItems().collectAsState()
    val columns by preferences.columns().collectAsState()
    val resume by preferences.showContinueReadingButton().collectAsState()
    val unseen by preferences.unreadBadge().collectAsState()
    val downloaded by preferences.downloadBadge().collectAsState()
    val language by preferences.languageBadge().collectAsState()
    val source by preferences.sourceBadge().collectAsState()
    val default = stringResource(MR.strings.label_default)
    val query = state.query.orEmpty().trim()
    val showGlobal: @Composable () -> Unit = {
        if (query.isNotEmpty()) {
            TextButton(
                onClick = { onGlobalSearch(query) },
                modifier = Modifier.testTag("anime.library.searchEverywhere"),
            ) { Text(stringResource(MR.strings.action_global_search_query, query)) }
        }
    }

    val emptyActions: @Composable () -> Unit = {
        if (state.options.activeFilters.isNotEmpty()) {
            TextButton(onClick = onResetFilters, modifier = Modifier.testTag("anime.library.resetFilters")) {
                Text(stringResource(MR.strings.action_filter_empty))
            }
        }
        if (!state.options.showHidden && state.categories.any { it.hidden }) {
            TextButton(onClick = onShowHidden, modifier = Modifier.testTag("anime.library.revealHidden")) {
                Text(stringResource(KMR.strings.action_show_hidden_categories))
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(padding)) {
        if (pages.isNotEmpty() && (pages.size > 1 || !pages.first().category.isSystemCategory)) {
            val current = pager.currentPage.coerceIn(pages.indices)
            if (tabs) {
                PrimaryScrollableTabRow(
                    selectedTabIndex = current,
                    edgePadding = 0.dp,
                    divider = {},
                    modifier = Modifier.testTag("anime.library.tabs"),
                ) {
                    pages.forEachIndexed { index, page ->
                        Tab(
                            selected = current == index,
                            onClick = { scope.launch { pager.animateScrollToPage(index) } },
                            modifier = Modifier.testTag("anime.library.category.${page.category.id}"),
                            unselectedContentColor = MaterialTheme.colorScheme.onSurface,
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (page.category.hidden) {
                                        Icon(
                                            Icons.Outlined.VisibilityOff,
                                            stringResource(KMR.strings.action_show_hidden_categories),
                                            Modifier.padding(end = 4.dp).size(16.dp),
                                        )
                                    }
                                    TabText(page.category.name.ifBlank { default }, page.items.size.takeIf { showCount })
                                }
                            },
                        )
                    }
                }
                HorizontalDivider()
            } else {
                ListGroupHeader(pages[current].category.name.ifBlank { default })
            }
        }

        PullRefresh(
            refreshing = refreshing,
            enabled = !refreshing && state.selection.isEmpty(),
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            if (pages.isEmpty()) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    AnimeEmpty(
                        stringResource(if (state.libraryEmpty) MR.strings.information_empty_library else MR.strings.no_results_found),
                    ) {
                        showGlobal()
                        emptyActions()
                    }
                }
            } else {
                HorizontalPager(
                    state = pager,
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.Top,
                    key = { pages[it].category.id },
                ) { index ->
                    val page = pages[index]
                    val mode = state.options.display
                    LibraryEntries(
                        entries = page.items,
                        mode = mode,
                        columns = columns,
                        showGlobal = showGlobal,
                        emptyActions = emptyActions,
                        empty = state.libraryEmpty,
                    ) { item ->
                        val badges = AnimeBadges(
                            unseen = if (unseen) item.entry.unreadCount else 0,
                            downloaded = if (downloaded) item.downloads else 0,
                            language = if (language) item.language else "",
                            source = if (source) item.sourceName else "",
                        )
                        val selected = item.id in state.selection
                        val play: (() -> Unit)? = if (resume && state.selection.isEmpty() && item.entry.unreadCount > 0) {
                            { onResume(item.anime) }
                        } else {
                            null
                        }
                        AnimeLibraryEntry(
                            anime = item.anime,
                            badges = badges,
                            mode = mode,
                            selected = selected,
                            onClick = { onClick(item.id) },
                            onLongClick = { onLongClick(item.id) },
                            onResume = play,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryEntries(
    entries: List<AnimeLibraryItem>,
    mode: LibraryDisplayMode,
    columns: Int,
    showGlobal: @Composable () -> Unit,
    emptyActions: @Composable () -> Unit,
    empty: Boolean,
    content: @Composable (AnimeLibraryItem) -> Unit,
) {
    val list = mode == LibraryDisplayMode.List
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cells = when {
            list -> GridCells.Fixed(1)
            columns > 0 -> GridCells.Fixed(animeGridColumns(columns, maxWidth))
            else -> GridCells.Adaptive(128.dp)
        }
        FastScrollLazyVerticalGrid(
            columns = cells,
            modifier = Modifier.fillMaxSize().testTag("anime.library.items"),
            contentPadding = PaddingValues(if (list) 0.dp else 8.dp),
            verticalArrangement = Arrangement.spacedBy(if (list) 0.dp else CommonMangaItemDefaults.GridVerticalSpacer),
            horizontalArrangement = Arrangement.spacedBy(CommonMangaItemDefaults.GridHorizontalSpacer),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) { showGlobal() }
            if (entries.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    AnimeEmpty(
                        message = stringResource(if (empty) MR.strings.information_empty_library else MR.strings.information_no_manga_category),
                        action = emptyActions,
                    )
                }
            }
            items(entries, key = { it.id }, contentType = { mode }) { item ->
                content(item)
            }
        }
    }
}

// Allow a 96 dp cover plus 4 dp of padding on either side of each tile.
internal fun animeGridColumns(requested: Int, width: Dp): Int {
    val gap = CommonMangaItemDefaults.GridHorizontalSpacer
    val capacity = ((width - 16.dp + gap) / (104.dp + gap)).toInt().coerceAtLeast(1)
    return requested.coerceIn(1, capacity)
}
