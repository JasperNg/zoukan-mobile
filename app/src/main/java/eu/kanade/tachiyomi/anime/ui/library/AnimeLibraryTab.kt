package eu.kanade.tachiyomi.anime.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.SnackbarHost
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cafe.adriel.voyager.navigator.tab.LocalTabNavigator
import cafe.adriel.voyager.navigator.tab.TabOptions
import eu.kanade.presentation.anime.components.AnimeCategoryDialog
import eu.kanade.presentation.anime.components.AnimeConfirmDialog
import eu.kanade.presentation.anime.components.AnimeLoadRetrySnackbar
import eu.kanade.presentation.anime.components.animeLibraryRefreshing
import eu.kanade.presentation.anime.library.AnimeLibraryContent
import eu.kanade.presentation.anime.library.AnimeLibrarySettings
import eu.kanade.presentation.anime.library.AnimeLibraryToolbar
import eu.kanade.presentation.anime.library.AnimeSelectionBar
import eu.kanade.presentation.util.Tab
import eu.kanade.tachiyomi.anime.data.library.AnimeLibraryUpdateJob
import eu.kanade.tachiyomi.anime.ui.AnimeRoutes
import eu.kanade.tachiyomi.anime.ui.detail.AnimeScreen
import eu.kanade.tachiyomi.anime.ui.detail.rememberAnimeSnackbar
import eu.kanade.tachiyomi.ui.home.HomeScreen
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.receiveAsFlow
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource

data object AnimeLibraryTab : Tab {
    private fun readResolve(): Any = AnimeLibraryTab

    private val settings = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val queries = Channel<String>(Channel.CONFLATED)

    override val options: TabOptions
        @Composable
        get() = TabOptions(
            index = 1u,
            title = stringResource(AYMR.strings.label_anime_library),
            icon = rememberVectorPainter(
                if (LocalTabNavigator.current.current.key == key) Icons.Filled.VideoLibrary else Icons.Outlined.VideoLibrary,
            ),
        )

    override suspend fun onReselect(navigator: Navigator) = settings.emit(Unit)

    suspend fun search(query: String) = queries.send(query)

    @Composable
    override fun Content() {
        val model = rememberScreenModel { AnimeLibraryScreenModel() }
        val state by model.state.collectAsStateWithLifecycle()
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val haptics = LocalHapticFeedback.current
        val host = rememberAnimeSnackbar(model)
        if (state.pages.isNotEmpty()) AnimeLoadRetrySnackbar(state.loadError, host, model::retry)
        val refreshing = animeLibraryRefreshing()
        var dialog by rememberSaveable { mutableStateOf<Dialog?>(null) }

        LaunchedEffect(model) { settings.collect { dialog = Dialog.Settings } }
        LaunchedEffect(model) { queries.receiveAsFlow().collect(model::search) }
        LaunchedEffect(state.selection.isNotEmpty()) { HomeScreen.showBottomNav(state.selection.isEmpty()) }
        LifecycleResumeEffect(model) {
            model.invalidateDownloads()
            onPauseOrDispose { }
        }
        BackHandler(enabled = state.selection.isNotEmpty()) { model.clearSelection() }
        val refresh = { AnimeLibraryUpdateJob.startNow(context) }
        val globalSearch: (String) -> Unit = { query ->
            AnimeRoutes.animeGlobalSearchScreen?.invoke(query.trim())?.let { navigator.push(it) }
        }
        val editCategories: (() -> Unit)? = AnimeRoutes.animeCategoryScreen?.let { route ->
            {
                dialog = null
                navigator.push(route())
            }
        }
        Scaffold(
            modifier = Modifier.testTag("anime.library"),
            topBar = {
                AnimeLibraryToolbar(
                    state = state,
                    refreshing = refreshing,
                    onClear = model::clearSelection,
                    onSelectAll = model::selectAll,
                    onSearch = model::search,
                    onGlobalSearch = globalSearch,
                    onEditCategories = editCategories,
                    onSettings = { dialog = Dialog.Settings },
                    onRefresh = refresh,
                )
            },
            bottomBar = {
                if (state.selection.isNotEmpty()) {
                    AnimeSelectionBar(
                        onCategory = { dialog = Dialog.Categories },
                        onMarkSeen = model::markSeen,
                        onDownload = model::downloadUnseen,
                        onRemove = { dialog = Dialog.Remove },
                    )
                }
            },
            snackbarHost = { SnackbarHost(host) },
        ) { padding ->
            AnimeLibraryContent(
                state = state,
                preferences = model.preferences,
                padding = padding,
                refreshing = refreshing,
                onRefresh = refresh,
                onRetry = model::retry,
                onCategory = model::setCategory,
                onClick = { id ->
                    if (state.selection.isEmpty()) navigator.push(AnimeScreen(id)) else model.toggle(id)
                },
                onLongClick = { id ->
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    model.toggle(id)
                },
                onResume = model::resume,
                onGlobalSearch = globalSearch,
                onResetFilters = model::clearFilters,
                onShowHidden = { model.preferences.showHiddenCategories().set(true) },
            )
        }
        when (dialog) {
            Dialog.Settings -> AnimeLibrarySettings(model, state) { dialog = null }
            Dialog.Categories -> AnimeCategoryDialog(
                categories = state.selectableCategories,
                memberships = state.selected.map { it.entry.categories },
                onDismiss = { dialog = null },
                onEdit = editCategories,
                onConfirm = {
                    dialog = null
                    model.changeCategories(it)
                },
            )
            Dialog.Remove -> AnimeConfirmDialog(
                title = stringResource(MR.strings.remove_from_library),
                text = state.selected.joinToString("\n") { it.anime.title },
                tag = "anime.library.remove",
                onDismiss = { dialog = null },
            ) {
                dialog = null
                model.remove()
            }
            null -> Unit
        }
    }

    private enum class Dialog { Settings, Categories, Remove }
}
