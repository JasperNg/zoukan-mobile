package eu.kanade.tachiyomi.anime.ui.download

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.anime.category.ReorderableAnimeList
import eu.kanade.presentation.anime.download.AnimeDownloadItem
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.anime.ui.browse.openAnime
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.i18n.ank.ANKMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.util.plus

class AnimeDownloadQueueScreen : Screen() {
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val model = rememberScreenModel { AnimeDownloadQueueScreenModel() }
        val queue by model.queue.collectAsState()
        val running by model.running.collectAsState()
        var confirmClear by rememberSaveable { mutableStateOf(false) }
        Scaffold(
            topBar = { behavior ->
                AppBar(
                    title = stringResource(MR.strings.label_download_queue),
                    subtitle = stringResource(AYMR.strings.label_anime),
                    navigateUp = navigator::pop,
                    scrollBehavior = behavior,
                    actions = {
                        if (queue.isNotEmpty()) {
                            IconButton(onClick = { confirmClear = true }, modifier = Modifier.testTag("anime_queue_clear")) {
                                Icon(Icons.Outlined.DeleteSweep, stringResource(ANKMR.strings.action_clear_queue))
                            }
                        }
                    },
                )
            },
            floatingActionButton = {
                if (queue.isNotEmpty()) {
                    ExtendedFloatingActionButton(
                        modifier = Modifier.testTag("anime_queue_pause_resume"),
                        text = { Text(stringResource(if (running) MR.strings.action_pause else MR.strings.action_resume)) },
                        icon = { Icon(if (running) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, null) },
                        onClick = { if (running) model.pause() else model.resume() },
                    )
                }
            },
        ) { padding ->
            if (queue.isEmpty()) {
                EmptyScreen(MR.strings.information_no_downloads, Modifier.padding(padding))
            } else {
                ReorderableAnimeList(
                    entries = queue,
                    id = { it.episode.id },
                    padding = padding + PaddingValues(bottom = 88.dp),
                    onMove = model::changeOrder,
                ) { download ->
                    AnimeDownloadItem(
                        download = download,
                        onOpen = { navigator.openAnime(download.anime) },
                        onMove = { top -> model.changeOrder(download, if (top) 0 else queue.lastIndex) },
                        onCancel = { model.cancel(download) },
                    )
                }
            }
        }
        if (confirmClear) {
            AlertDialog(
                title = { Text(stringResource(ANKMR.strings.clear_queue_confirmation)) },
                text = { Text(stringResource(ANKMR.strings.clear_queue_confirmation_message)) },
                onDismissRequest = { confirmClear = false },
                confirmButton = {
                    TextButton(onClick = {
                        model.clear()
                        confirmClear = false
                    }) { Text(stringResource(MR.strings.action_cancel_all)) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmClear = false }) { Text(stringResource(MR.strings.action_cancel)) }
                },
            )
        }
    }
}
