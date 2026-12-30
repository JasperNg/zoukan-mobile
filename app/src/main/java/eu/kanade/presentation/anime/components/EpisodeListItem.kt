package eu.kanade.presentation.anime.components

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.BookmarkRemove
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.presentation.manga.components.ChapterDownloadIndicator
import eu.kanade.presentation.manga.components.swipeAction
import eu.kanade.presentation.manga.components.swipeActionThreshold
import eu.kanade.tachiyomi.anime.data.download.model.AnimeDownload
import eu.kanade.tachiyomi.anime.preferences.AnimeDownloadPreferences
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.util.lang.toLocalDate
import eu.kanade.tachiyomi.util.lang.toRelativeString
import me.saket.swipe.SwipeableActionsBox
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.components.material.IconButtonTokens
import tachiyomi.presentation.core.components.material.SECONDARY_ALPHA
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.presentation.core.util.selectedBackground
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
internal fun allowFillerDownloads(): Boolean {
    val preference = remember { Injekt.get<AnimeDownloadPreferences>().downloadFillermarkedEpisodes() }
    return preference.collectAsState().value
}

@Composable
fun EpisodeListItem(
    episode: Episode,
    sourceId: Long,
    showNumber: Boolean,
    showPreview: Boolean,
    showSummary: Boolean,
    allowFillerDownloads: Boolean,
    downloaded: Boolean,
    queued: AnimeDownload?,
    selected: Boolean,
    selecting: Boolean,
    onSelect: () -> Unit,
    onPlay: () -> Unit,
    onToggleSeen: () -> Unit,
    onToggleBookmark: () -> Unit,
    onToggleFiller: () -> Unit,
    onDownload: (ChapterDownloadAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tag = "anime.episode.${episode.id}"
    val colors = MaterialTheme.colorScheme
    val title = if (showNumber && episode.isRecognizedNumber) {
        stringResource(AYMR.strings.display_mode_episode, formatEpisodeNumber(episode.episodeNumber))
    } else {
        episode.name
    }
    val seenAction = swipeAction(
        onSwipe = onToggleSeen,
        icon = if (episode.seen) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
        background = colors.primaryContainer,
        isUndo = episode.seen,
    )
    val bookmarkAction = swipeAction(
        onSwipe = onToggleBookmark,
        icon = if (episode.bookmark) Icons.Outlined.BookmarkRemove else Icons.Outlined.BookmarkAdd,
        background = colors.primaryContainer,
        isUndo = episode.bookmark,
    )
    SwipeableActionsBox(
        modifier = modifier.clipToBounds(),
        startActions = if (selecting) emptyList() else listOf(seenAction),
        endActions = if (selecting) emptyList() else listOf(bookmarkAction),
        swipeThreshold = swipeActionThreshold,
        backgroundUntilSwipeThreshold = colors.surfaceContainerLowest,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().testTag(tag).selectedBackground(selected)
                .semantics { this.selected = selected }
                .combinedClickable(
                    role = Role.Button,
                    onClickLabel = if (selecting) null else stringResource(AYMR.strings.action_play),
                    onClick = if (selecting) onSelect else onPlay,
                    onLongClick = onSelect,
                )
                .padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showPreview && !episode.previewUrl.isNullOrBlank()) {
                        AnimeThumbnail(
                            episode.previewUrl,
                            sourceId,
                            Modifier.weight(1f, fill = false).padding(end = 8.dp)
                                .width(96.dp).aspectRatio(16f / 9).clip(MaterialTheme.shapes.small),
                        )
                    }
                    Column(Modifier.weight(2f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (!episode.seen) Icon(Icons.Filled.Circle, null, Modifier.size(8.dp), tint = colors.primary)
                            if (episode.bookmark) Icon(Icons.Filled.Bookmark, null, Modifier.size(16.dp), tint = colors.primary)
                            if (episode.fillermark) FillermarkBadge()
                            Text(
                                text = title,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurface.copy(alpha = if (episode.seen) DISABLED_ALPHA else 1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val context = LocalContext.current
                        val info = listOfNotNull(
                            episode.dateUpload.takeIf { it > 0 }?.toLocalDate()?.toRelativeString(context),
                            episode.scanlator?.takeIf { it.isNotBlank() },
                        ).joinToString(" · ")
                        if (info.isNotBlank()) {
                            Text(
                                info,
                                color = colors.onSurface.copy(alpha = if (episode.seen) DISABLED_ALPHA else SECONDARY_ALPHA),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        PlaybackProgress(episode.lastSecondSeen, episode.totalSeconds, episode.seen)
                    }
                }
                if (showSummary && !episode.summary.isNullOrBlank()) {
                    Text(
                        text = episode.summary.orEmpty(),
                        modifier = Modifier.padding(top = 8.dp),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            if (!selecting) {
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides IconButtonTokens.StateLayerSize) {
                    EpisodeSeenButton(episode.seen, "$tag.seen", onToggleSeen)
                    AnimeAction(
                        icon = if (episode.bookmark) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                        description = stringResource(
                            if (episode.bookmark) AYMR.strings.action_remove_bookmark_episode else AYMR.strings.action_bookmark_episode,
                        ),
                        tag = "$tag.bookmark",
                        tint = if (episode.bookmark) colors.primary else colors.onSurfaceVariant,
                        onClick = onToggleBookmark,
                    )
                    FillermarkButton(
                        marked = episode.fillermark,
                        modifier = Modifier.testTag("$tag.filler"),
                        onClick = onToggleFiller,
                    )
                    if (sourceId != LocalAnimeSource.ID) {
                        AnimeDownloadButton(
                            downloaded = downloaded,
                            queued = queued,
                            canStart = allowFillerDownloads || !episode.fillermark,
                            tag = "$tag.download",
                            onDownload = onDownload,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun EpisodeSeenButton(seen: Boolean, tag: String, onToggle: () -> Unit) {
    AnimeAction(
        icon = if (seen) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
        description = stringResource(if (seen) AYMR.strings.action_mark_as_unseen else AYMR.strings.action_mark_as_seen),
        tag = tag,
        tint = if (seen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        onClick = onToggle,
    )
}

@Composable
internal fun AnimeDownloadButton(
    downloaded: Boolean,
    queued: AnimeDownload?,
    canStart: Boolean,
    tag: String,
    onDownload: (ChapterDownloadAction) -> Unit,
) {
    if (!canStart && !downloaded && queued == null) return
    val state = when {
        downloaded -> Download.State.DOWNLOADED
        queued == null -> Download.State.NOT_DOWNLOADED
        else -> when (queued.statusFlow.collectAsStateWithLifecycle().value) {
            AnimeDownload.State.NOT_DOWNLOADED -> Download.State.NOT_DOWNLOADED
            AnimeDownload.State.QUEUE -> Download.State.QUEUE
            AnimeDownload.State.DOWNLOADING -> Download.State.DOWNLOADING
            AnimeDownload.State.DOWNLOADED -> Download.State.DOWNLOADED
            AnimeDownload.State.ERROR -> Download.State.ERROR
        }
    }
    val progress = queued?.progressFlow?.collectAsStateWithLifecycle()?.value?.coerceIn(0, 100) ?: 0
    val description = when (state) {
        Download.State.NOT_DOWNLOADED -> stringResource(MR.strings.action_download)
        Download.State.QUEUE -> stringResource(MR.strings.label_download_queue)
        Download.State.DOWNLOADING -> stringResource(AYMR.strings.episode_downloading_progress, progress)
        Download.State.DOWNLOADED -> stringResource(MR.strings.label_downloaded)
        Download.State.ERROR -> stringResource(MR.strings.update_check_notification_download_error)
    }
    var confirm by remember(tag) { mutableStateOf(false) }
    ChapterDownloadIndicator(
        enabled = true,
        downloadStateProvider = { state },
        downloadProgressProvider = { progress },
        modifier = Modifier.testTag(tag).semantics { stateDescription = description },
        onClick = { if (it == ChapterDownloadAction.DELETE) confirm = true else onDownload(it) },
    )
    if (confirm) {
        AnimeConfirmDialog(
            title = stringResource(MR.strings.action_delete),
            text = stringResource(AYMR.strings.confirm_delete_episodes),
            tag = "$tag.delete",
            onDismiss = { confirm = false },
        ) {
            confirm = false
            onDownload(ChapterDownloadAction.DELETE)
        }
    }
}

@Composable
internal fun PlaybackProgress(positionMs: Long, durationMs: Long, seen: Boolean) {
    val position = positionMs.takeUnless { seen } ?: 0
    if (durationMs <= 0 && position <= 0) return
    val text = when {
        durationMs <= 0 -> formatPlaybackTime(position)
        position <= 0 -> formatPlaybackTime(durationMs)
        else -> stringResource(
            AYMR.strings.episode_progress,
            formatPlaybackTime(position.coerceAtMost(durationMs)),
            formatPlaybackTime(durationMs),
        )
    }
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (position > 0 && durationMs > 0) {
        LinearProgressIndicator(
            progress = { (position.toFloat() / durationMs).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

internal fun formatEpisodeNumber(number: Double) = number.toString().removeSuffix(".0")

// PlayerProgress stores milliseconds in the domain's lastSecondSeen and totalSeconds fields.
internal fun formatPlaybackTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    val minutes = seconds / 60
    val hours = minutes / 60
    val remainder = (seconds % 60).toString().padStart(2, '0')
    return if (hours == 0L) "$minutes:$remainder" else "$hours:${(minutes % 60).toString().padStart(2, '0')}:$remainder"
}
