package eu.kanade.tachiyomi.anime.ui.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.paging.compose.collectAsLazyPagingItems
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.base.BasePreferences
import eu.kanade.presentation.anime.browse.AnimeFilterSheet
import eu.kanade.presentation.anime.browse.AnimeListingChips
import eu.kanade.presentation.anime.browse.AnimeResultsGrid
import eu.kanade.presentation.anime.browse.BulkCategoryDialog
import eu.kanade.presentation.browse.components.SavedSearchCreateDialog
import eu.kanade.presentation.browse.components.SavedSearchDeleteDialog
import eu.kanade.presentation.components.AppBarTitle
import eu.kanade.presentation.components.BulkSelectionToolbar
import eu.kanade.presentation.components.SearchToolbar
import eu.kanade.presentation.util.Screen
import kotlinx.collections.immutable.toPersistentList
import tachiyomi.anime.domain.source.model.SavedSearch
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class BrowseAnimeSourceScreen(
    private val sourceId: Long,
    private val query: String? = null,
    private val savedSearchId: Long? = null,
) : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val model = rememberScreenModel { BrowseAnimeSourceScreenModel(sourceId, query, savedSearchId) }
        val state by model.state.collectAsState()
        val results = model.results.collectAsLazyPagingItems()
        val snackbar = remember { SnackbarHostState() }
        val source = state.source
        val selection = state.selection
        var saving by rememberSaveable { mutableStateOf(false) }
        var deleting by remember { mutableStateOf<SavedSearch?>(null) }

        LaunchedEffect(source) {
            if (source != null && !Injekt.get<BasePreferences>().incognitoMode.get()) {
                lastAnimeSource().set(source.id)
            }
        }
        LaunchedEffect(state.error) {
            state.error?.let {
                snackbar.showSnackbar(it)
                model.clearError()
            }
        }
        BackHandler(enabled = selection != null || state.toolbarQuery != null) {
            if (selection != null) model.clearSelection() else model.show(AnimeListing())
        }
        Scaffold(
            topBar = {
                Column {
                    if (selection != null) {
                        BulkSelectionToolbar(
                            selectedCount = selection.size,
                            isRunning = state.adding,
                            onClickClearSelection = model::clearSelection,
                            onChangeCategoryClick = model::addFavorites,
                            onSelectAll = { model.selectAll(results.itemSnapshotList.items) },
                            onReverseSelection = { model.selectAll(results.itemSnapshotList.items, invert = true) },
                        )
                    } else {
                        SearchToolbar(
                            titleContent = { AppBarTitle(source?.name ?: sourceId.toString()) },
                            searchQuery = state.toolbarQuery,
                            onChangeSearchQuery = model::editQuery,
                            onSearch = model::search,
                            onClickCloseSearch = { model.show(AnimeListing()) },
                            navigateUp = navigator::pop,
                            searchEnabled = source != null,
                            actions = {
                                if (source != null) {
                                    if (state.toolbarQuery != null) {
                                        IconButton(
                                            onClick = { saving = true },
                                            modifier = Modifier.testTag("anime_save_search"),
                                        ) {
                                            Icon(Icons.Outlined.Save, stringResource(SYMR.strings.save_search))
                                        }
                                    }
                                    IconButton(
                                        onClick = model::startSelection,
                                        modifier = Modifier.testTag("anime_bulk_select"),
                                    ) {
                                        Icon(Icons.Outlined.SelectAll, stringResource(KMR.strings.action_bulk_select))
                                    }
                                }
                            },
                        )
                        if (source != null) {
                            AnimeListingChips(
                                state = state,
                                onShow = model::show,
                                onFilters = { model.editFilters() },
                                onApply = model::applySavedSearch,
                                onDelete = { deleting = it },
                            )
                        }
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            when {
                state.loading -> LoadingScreen()
                source == null -> EmptyScreen(
                    stringResource(MR.strings.source_not_installed, sourceId.toString()),
                    Modifier.padding(padding),
                )
                else -> AnimeResultsGrid(
                    state = state,
                    source = source,
                    contentPadding = padding,
                    results = results,
                    onClick = { if (selection == null) navigator.openAnime(it, fromSource = true) else model.toggle(it) },
                    onLongClick = model::toggle,
                    onReset = { model.show(AnimeListing(state.listing?.query.orEmpty())) },
                )
            }
        }

        state.filterDraft?.let { filters ->
            AnimeFilterSheet(
                filters = filters,
                query = state.filterQuery.orEmpty(),
                onQueryChange = model::editFilterQuery,
                onReset = { model.editFilters(reset = true) },
                onSave = { saving = true },
                onFilter = { model.applyFilters(filters) },
                onDismiss = model::dismissFilters,
            )
        }
        if (saving) {
            SavedSearchCreateDialog(
                onDismissRequest = { saving = false },
                currentSavedSearches = state.savedSearches.map { it.name }.toPersistentList(),
                saveSearch = { model.saveSearch(it, state.filterDraft) },
            )
        }
        deleting?.let { search ->
            SavedSearchDeleteDialog(
                onDismissRequest = { deleting = null },
                name = search.name,
                deleteSavedSearch = { model.deleteSearch(search.id) },
            )
        }
        state.categoryOptions?.let {
            BulkCategoryDialog(categories = it, onDismiss = model::dismissCategories, onConfirm = model::commitFavorites)
        }
    }
}
