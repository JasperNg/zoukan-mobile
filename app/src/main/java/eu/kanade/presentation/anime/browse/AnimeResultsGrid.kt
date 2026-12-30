package eu.kanade.presentation.anime.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.FilterListOff
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemKey
import eu.kanade.presentation.anime.library.columns
import eu.kanade.presentation.library.components.CommonMangaItemDefaults
import eu.kanade.tachiyomi.anime.preferences.AnimeLibraryPreferences
import eu.kanade.tachiyomi.anime.ui.browse.AnimeListing
import eu.kanade.tachiyomi.anime.ui.browse.BrowseAnimeSourceScreenModel
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.anime.data.source.NoResultsException
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.category.model.Category
import tachiyomi.anime.domain.library.model.LibraryDisplayMode
import tachiyomi.anime.domain.source.interactor.GetRemoteManga
import tachiyomi.anime.domain.source.model.SavedSearch
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.EmptyScreenAction
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.presentation.core.util.plus
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
internal fun AnimeListingChips(
    state: BrowseAnimeSourceScreenModel.State,
    onShow: (AnimeListing) -> Unit,
    onFilters: () -> Unit,
    onApply: (SavedSearch) -> Unit,
    onDelete: (SavedSearch) -> Unit,
) {
    val listing = state.listing
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            FilterChip(
                selected = listing?.query == GetRemoteManga.QUERY_POPULAR,
                onClick = { onShow(AnimeListing()) },
                label = { Text(stringResource(MR.strings.popular)) },
                leadingIcon = { Icon(Icons.Outlined.Favorite, null, Modifier.size(18.dp)) },
            )
        }
        if (state.source?.supportsLatest == true) {
            item {
                FilterChip(
                    selected = listing?.query == GetRemoteManga.QUERY_LATEST,
                    onClick = { onShow(AnimeListing(GetRemoteManga.QUERY_LATEST)) },
                    label = { Text(stringResource(MR.strings.latest)) },
                    leadingIcon = { Icon(Icons.Outlined.NewReleases, null, Modifier.size(18.dp)) },
                )
            }
        }
        item {
            FilterChip(
                selected = listing?.isSearch == true && listing.savedSearchId == null,
                onClick = onFilters,
                label = { Text(stringResource(MR.strings.action_filter)) },
                leadingIcon = { Icon(Icons.Outlined.FilterList, null, Modifier.size(18.dp)) },
            )
        }
        items(state.savedSearches, key = { it.id }) { search ->
            InputChip(
                modifier = Modifier.testTag("anime_saved_search_chip"),
                selected = listing?.savedSearchId == search.id,
                onClick = { onApply(search) },
                label = { Text(search.name, maxLines = 1) },
                trailingIcon = {
                    Icon(
                        Icons.Outlined.Close,
                        stringResource(MR.strings.action_delete),
                        Modifier.clickable { onDelete(search) }.padding(4.dp).size(16.dp),
                    )
                },
            )
        }
    }
}

internal data class AnimeBrowseCells(val requested: Int) : GridCells {
    override fun Density.calculateCrossAxisCellSizes(availableSize: Int, spacing: Int): List<Int> {
        // The grid has already subtracted content padding. AnimeEntry adds 4 dp on each side of the cover.
        val minimum = 96.dp.roundToPx() + 2 * 4.dp.roundToPx()
        val capacity = ((availableSize + spacing) / (minimum + spacing)).coerceAtLeast(1)
        return with(GridCells.Fixed(minOf(requested, capacity))) {
            calculateCrossAxisCellSizes(availableSize, spacing)
        }
    }
}

@Composable
internal fun AnimeResultsGrid(
    state: BrowseAnimeSourceScreenModel.State,
    source: AnimeCatalogueSource,
    contentPadding: PaddingValues,
    results: LazyPagingItems<Anime>,
    onClick: (Anime) -> Unit,
    onLongClick: (Anime) -> Unit,
    onReset: () -> Unit,
) {
    val prefs = remember { Injekt.get<AnimeLibraryPreferences>() }
    val mode by prefs.displayMode().collectAsState()
    val columns by prefs.columns().collectAsState()
    val list = mode == LibraryDisplayMode.List
    val scroll = rememberLazyGridState()
    LaunchedEffect(state.listing) { scroll.scrollToItem(0) }
    val loading = results.loadState
    val refresh = loading.refresh
    if (results.itemCount == 0) {
        when {
            refresh is LoadState.Loading || state.listing == null -> LoadingScreen()
            refresh is LoadState.Error && refresh.error !is NoResultsException -> EmptyScreen(
                message = refresh.error.message ?: stringResource(MR.strings.internal_error),
                modifier = Modifier.padding(contentPadding),
                actions = persistentListOf(
                    EmptyScreenAction(MR.strings.action_retry, Icons.Outlined.Refresh, results::retry),
                ).let { actions ->
                    if (state.listing.filtersJson != null) {
                        actions.adding(
                            EmptyScreenAction(MR.strings.action_filter_empty, Icons.Outlined.FilterListOff, onReset),
                        )
                    } else {
                        actions
                    }
                },
            )
            else -> EmptyScreen(MR.strings.no_results_found, Modifier.padding(contentPadding))
        }
        return
    }
    LazyVerticalGrid(
        columns = when {
            list -> GridCells.Fixed(1)
            columns > 0 -> AnimeBrowseCells(columns)
            else -> GridCells.Adaptive(128.dp)
        },
        state = scroll,
        contentPadding = contentPadding + PaddingValues(if (list) 0.dp else 8.dp),
        horizontalArrangement = Arrangement.spacedBy(CommonMangaItemDefaults.GridHorizontalSpacer),
        verticalArrangement = Arrangement.spacedBy(if (list) 0.dp else CommonMangaItemDefaults.GridVerticalSpacer),
    ) {
        items(results.itemCount, key = results.itemKey { it.id }) { index ->
            val anime = results[index] ?: return@items
            AnimeCoverTile(
                anime = anime,
                mode = mode,
                source = source,
                isSelected = state.selection?.containsKey(anime.id) == true,
                inLibrary = state.isFavorite(anime),
                onClick = { onClick(anime) },
                onLongClick = if (state.isFavorite(anime)) {
                    null
                } else {
                    { onLongClick(anime) }
                },
            )
        }
        when (loading.append) {
            is LoadState.Loading -> item(span = { GridItemSpan(maxLineSpan) }) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            is LoadState.Error -> item(span = { GridItemSpan(maxLineSpan) }) {
                TextButton(onClick = results::retry) { Text(stringResource(MR.strings.action_retry)) }
            }
            else -> Unit
        }
    }
}

@Composable
internal fun BulkCategoryDialog(
    categories: List<Category>,
    onDismiss: () -> Unit,
    onConfirm: (List<Long>) -> Unit,
) {
    var checked by rememberSaveable { mutableStateOf(listOf<Long>()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(MR.strings.action_move_category)) },
        text = {
            LazyColumn {
                items(categories, key = { it.id }) { category ->
                    val selected = category.id in checked
                    ListItem(
                        modifier = Modifier.toggleable(selected, role = Role.Checkbox) {
                            checked = if (it) checked + category.id else checked - category.id
                        },
                        content = { Text(category.name) },
                        leadingContent = { Checkbox(checked = selected, onCheckedChange = null) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(checked) }) { Text(stringResource(MR.strings.add_to_library)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
        },
    )
}
