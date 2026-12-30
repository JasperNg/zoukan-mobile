package eu.kanade.presentation.anime.download

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.VerticalAlignBottom
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.anime.data.download.model.AnimeDownload
import sh.calvin.reorderable.ReorderableCollectionItemScope
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun ReorderableCollectionItemScope.AnimeDownloadItem(
    download: AnimeDownload,
    onOpen: () -> Unit,
    onMove: (Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    val status by download.statusFlow.collectAsState()
    val progress by download.progressFlow.collectAsState()
    ElevatedCard(Modifier.testTag("anime_queue_item")) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.DragHandle, null, Modifier.draggableHandle().padding(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    download.anime.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    download.episode.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val label = when (status) {
                    AnimeDownload.State.ERROR -> stringResource(AYMR.strings.download_error)
                    AnimeDownload.State.DOWNLOADED -> stringResource(MR.strings.label_downloaded)
                    AnimeDownload.State.DOWNLOADING -> if (progress < 0) {
                        stringResource(MR.strings.ext_downloading)
                    } else {
                        stringResource(AYMR.strings.episode_downloading_progress, progress)
                    }
                    else -> stringResource(MR.strings.ext_pending)
                }
                Text(
                    download.source.name + " · " + label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (status == AnimeDownload.State.ERROR) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            Box {
                var menu by remember { mutableStateOf(false) }
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Outlined.MoreVert, stringResource(MR.strings.action_menu_overflow_description))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(MR.strings.action_move_to_top)) },
                        leadingIcon = { Icon(Icons.Outlined.VerticalAlignTop, null) },
                        onClick = {
                            menu = false
                            onMove(true)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(MR.strings.action_move_to_bottom)) },
                        leadingIcon = { Icon(Icons.Outlined.VerticalAlignBottom, null) },
                        onClick = {
                            menu = false
                            onMove(false)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(MR.strings.action_cancel)) },
                        leadingIcon = { Icon(Icons.Outlined.Close, stringResource(MR.strings.action_cancel)) },
                        modifier = Modifier.testTag("anime_queue_cancel"),
                        onClick = {
                            menu = false
                            onCancel()
                        },
                    )
                }
            }
        }
        if (status == AnimeDownload.State.DOWNLOADING) {
            if (progress < 0) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0, 100) / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
