package eu.kanade.tachiyomi.anime.ui.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Reorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.anime.browse.AnimeFeedPicker
import eu.kanade.presentation.anime.browse.AnimePreviewRow
import eu.kanade.presentation.anime.category.ReorderableAnimeList
import eu.kanade.presentation.browse.components.FeedOrderListItem
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.TabContent
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.EmptyScreenAction
import tachiyomi.presentation.core.screens.LoadingScreen

@Composable
fun Screen.AnimeFeedTabContent(): TabContent {
    val model = rememberScreenModel { AnimeFeedScreenModel() }
    val state by model.state.collectAsState()
    val navigator = LocalNavigator.currentOrThrow
    var reordering by rememberSaveable { mutableStateOf(false) }
    var removing by remember { mutableStateOf<AnimeFeedScreenModel.Row?>(null) }
    return TabContent(
        titleRes = SYMR.strings.feed,
        actions = persistentListOf(
            AppBar.Action(
                title = stringResource(MR.strings.action_add),
                icon = Icons.Outlined.Add,
                onClick = model::chooseSource,
            ),
            AppBar.Action(
                title = stringResource(if (reordering) MR.strings.action_ok else KMR.strings.action_sort_feed),
                icon = if (reordering) Icons.Outlined.Done else Icons.Outlined.Reorder,
                onClick = { reordering = !reordering },
                enabled = reordering || !state.rows.isNullOrEmpty(),
            ),
            AppBar.OverflowAction(stringResource(MR.strings.action_webview_refresh), model::refresh),
        ),
    ) { padding, snackbar ->
        BackHandler(enabled = reordering) { reordering = false }
        LaunchedEffect(model) { model.start() }
        val failure = stringResource(MR.strings.internal_error)
        LaunchedEffect(state.failed) {
            if (state.failed) {
                snackbar.showSnackbar(failure)
                model.clearError()
            }
        }
        val rows = state.rows
        val error = state.loadError
        when {
            error != null -> EmptyScreen(
                message = error,
                modifier = Modifier.padding(padding),
                actions = persistentListOf(
                    EmptyScreenAction(MR.strings.action_retry, Icons.Outlined.Refresh, model::refresh),
                ),
            )
            rows == null -> LoadingScreen()
            rows.isEmpty() -> EmptyScreen(
                SYMR.strings.feed_tab_empty,
                Modifier.padding(padding),
                actions = persistentListOf(EmptyScreenAction(MR.strings.action_add, Icons.Outlined.Add, model::chooseSource)),
            )
            reordering -> ReorderableAnimeList(
                entries = rows,
                padding = padding,
                id = { it.feed.id },
                onMove = { row, index -> model.changeOrder(row.feed, index) },
            ) { row ->
                FeedOrderListItem(
                    title = listOfNotNull(row.title, row.source?.name?.takeIf { row.search != null }).joinToString(" · "),
                    onDelete = { removing = row },
                )
            }
            else -> LazyColumn(contentPadding = padding) {
                items(rows, key = { it.feed.id }) { row ->
                    AnimePreviewRow(
                        title = row.title,
                        subtitle = when {
                            row.search != null -> row.source?.name
                            row.source?.supportsLatest == true -> stringResource(MR.strings.latest)
                            else -> stringResource(MR.strings.popular)
                        },
                        source = row.source,
                        preview = row.preview,
                        onOpen = {
                            navigator.push(BrowseAnimeSourceScreen(row.feed.source, row.listing.query, row.feed.savedSearch))
                        },
                        onAnime = { navigator.openAnime(it, fromSource = true) },
                        onRetry = { model.reload(row) },
                        actions = {
                            IconButton(onClick = { removing = row }) {
                                Icon(Icons.Outlined.Delete, stringResource(MR.strings.action_delete))
                            }
                        },
                    )
                }
            }
        }
        state.available?.let {
            AnimeFeedPicker(
                state = state,
                sources = it,
                onSource = model::chooseSearch,
                onAdd = model::createFeed,
                onBack = model::chooseSource,
                onDismiss = model::dismissPicker,
            )
        }
        removing?.let { row ->
            AlertDialog(
                title = { Text(stringResource(SYMR.strings.feed_delete)) },
                text = { Text(row.title) },
                onDismissRequest = { removing = null },
                confirmButton = {
                    TextButton(onClick = {
                        model.removeFeed(row.feed)
                        removing = null
                    }) { Text(stringResource(MR.strings.action_delete)) }
                },
                dismissButton = {
                    TextButton(onClick = { removing = null }) { Text(stringResource(MR.strings.action_cancel)) }
                },
            )
        }
    }
}
