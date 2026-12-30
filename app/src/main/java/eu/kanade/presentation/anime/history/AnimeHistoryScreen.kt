package eu.kanade.presentation.anime.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.anime.components.AnimeAction
import eu.kanade.presentation.anime.components.AnimeCancelButton
import eu.kanade.presentation.anime.components.AnimeConfirmDialog
import eu.kanade.presentation.anime.components.AnimeCover
import eu.kanade.presentation.anime.components.AnimeEmpty
import eu.kanade.presentation.anime.components.AnimeSearchBar
import eu.kanade.presentation.anime.components.PlaybackProgress
import eu.kanade.presentation.anime.components.formatEpisodeNumber
import eu.kanade.presentation.components.relativeDateText
import eu.kanade.tachiyomi.anime.ui.history.AnimeHistoryScreenModel
import eu.kanade.tachiyomi.anime.ui.history.HistoryRemoval
import eu.kanade.tachiyomi.util.lang.toTimestampString
import tachiyomi.anime.domain.history.model.HistoryWithRelations
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.LabeledCheckbox
import tachiyomi.presentation.core.components.ListGroupHeader
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LoadingScreen

@Composable
internal fun AnimeHistoryScreen(
    state: AnimeHistoryScreenModel.State,
    modifier: Modifier,
    showTopBar: Boolean,
    snackbarHost: SnackbarHostState,
    onSearch: (String?) -> Unit,
    onOpen: (Long) -> Unit,
    onResume: (HistoryWithRelations) -> Unit,
    onRemove: (HistoryRemoval) -> Unit,
    mediaSwitcher: @Composable () -> Unit = {},
) {
    var clearAll by rememberSaveable { mutableStateOf(false) }
    var removing by remember { mutableStateOf<HistoryWithRelations?>(null) }
    Scaffold(
        modifier = modifier.testTag("anime.history"),
        topBar = {
            Column {
                if (showTopBar) {
                    AnimeSearchBar(
                        title = stringResource(MR.strings.label_recent_manga),
                        tag = "anime.history",
                        query = state.query,
                        onQueryChange = onSearch,
                    ) {
                        if (state.hasHistory) {
                            AnimeAction(
                                Icons.Outlined.DeleteSweep,
                                stringResource(MR.strings.pref_clear_history),
                                "anime.history.clear",
                            ) { clearAll = true }
                        }
                    }
                }
                mediaSwitcher()
            }
        },
        snackbarHost = { SnackbarHost(snackbarHost) },
    ) { padding ->
        when {
            state.loading -> Box(Modifier.fillMaxSize().padding(padding)) { LoadingScreen() }
            state.days.isEmpty() -> Box(Modifier.fillMaxSize().padding(padding)) {
                val message = if (state.query.isNullOrBlank()) {
                    AYMR.strings.information_no_recent_anime
                } else {
                    MR.strings.no_results_found
                }
                AnimeEmpty(stringResource(message))
            }
            else -> LazyColumn(modifier = Modifier.fillMaxSize().testTag("anime.history.list"), contentPadding = padding) {
                if (!showTopBar) {
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { clearAll = true }, modifier = Modifier.testTag("anime.history.clear")) {
                                Text(stringResource(MR.strings.pref_clear_history))
                            }
                        }
                    }
                }
                state.days.forEach { (date, items) ->
                    item(key = date.toString(), contentType = "date") {
                        ListGroupHeader(text = relativeDateText(date))
                    }
                    items(items, key = { it.id }, contentType = { "history" }) { item ->
                        HistoryRow(
                            item = item,
                            onOpen = { onOpen(item.mangaId) },
                            onResume = { onResume(item) },
                            onRemove = { removing = item },
                        )
                    }
                }
            }
        }
    }
    if (clearAll) {
        AnimeConfirmDialog(
            title = stringResource(MR.strings.action_remove_everything),
            text = stringResource(MR.strings.clear_history_confirmation),
            tag = "anime.history.clear",
            onDismiss = { clearAll = false },
        ) {
            clearAll = false
            onRemove(HistoryRemoval.All)
        }
    }
    removing?.let { item ->
        var series by rememberSaveable(item.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(item.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(AYMR.strings.dialog_with_checkbox_remove_description_anime))
                    LabeledCheckbox(
                        label = stringResource(AYMR.strings.dialog_with_checkbox_reset_anime),
                        checked = series,
                        onCheckedChange = { series = it },
                        modifier = Modifier.testTag("anime.history.remove.series"),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    modifier = Modifier.testTag("anime.history.remove.confirm"),
                    onClick = {
                        removing = null
                        onRemove(if (series) HistoryRemoval.Series(item.mangaId) else HistoryRemoval.Episode(item.id))
                    },
                ) { Text(stringResource(MR.strings.action_remove)) }
            },
            dismissButton = { AnimeCancelButton { removing = null } },
        )
    }
}

@Composable
private fun HistoryRow(item: HistoryWithRelations, onOpen: () -> Unit, onResume: () -> Unit, onRemove: () -> Unit) {
    val tag = "anime.history.${item.id}"
    Row(
        modifier = Modifier.fillMaxWidth().testTag(tag)
            .clickable(role = Role.Button, onClickLabel = stringResource(MR.strings.action_resume), onClick = onResume)
            .heightIn(min = 96.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimeCover(
            cover = item.coverData,
            modifier = Modifier.width(48.dp).aspectRatio(2f / 3).clip(MaterialTheme.shapes.small)
                .testTag("$tag.cover").clickable(onClick = onOpen),
            contentDescription = item.title,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                item.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (item.read) DISABLED_ALPHA else 1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val episode = if (item.chapterNumber >= 0) {
                stringResource(AYMR.strings.display_mode_episode, formatEpisodeNumber(item.chapterNumber))
            } else {
                null
            }
            Text(
                text = listOfNotNull(episode, item.readAt?.toTimestampString()).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PlaybackProgress(item.lastPageRead, item.totalPages, item.read)
        }
        AnimeAction(Icons.Outlined.Delete, stringResource(MR.strings.action_remove), "$tag.remove") {
            onRemove()
        }
    }
}
