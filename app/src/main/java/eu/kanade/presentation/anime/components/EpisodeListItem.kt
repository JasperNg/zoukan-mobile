package eu.kanade.presentation.anime.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.presentation.manga.components.ChapterDownloadIndicator
import eu.kanade.tachiyomi.anime.data.download.model.AnimeDownload
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.util.lang.toLocalDate
import eu.kanade.tachiyomi.util.lang.toRelativeString
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.source.local.entries.anime.LocalAnimeSource

@Composable
fun EpisodeListItem(
    episode: Episode,
    sourceId: Long,
    showNumber: Boolean,
    showPreview: Boolean,
    showSummary: Boolean,
    downloaded: Boolean,
    queued: AnimeDownload?,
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
    Column(
        modifier = modifier.fillMaxWidth().testTag(tag)
            .clickable(role = Role.Button, onClick = onPlay)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (showPreview && !episode.previewUrl.isNullOrBlank()) {
                AnimeThumbnail(
                    episode.previewUrl,
                    sourceId,
                    Modifier.width(96.dp).aspectRatio(16f / 9).clip(MaterialTheme.shapes.small),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (episode.seen) FontWeight.Normal else FontWeight.SemiBold,
                    color = if (episode.seen) colors.onSurfaceVariant else colors.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                val context = LocalContext.current
                val info = listOfNotNull(
                    episode.dateUpload.takeIf { it > 0 }?.toLocalDate()?.toRelativeString(context),
                    episode.scanlator?.takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                if (info.isNotBlank()) {
                    Text(info, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                PlaybackProgress(episode.lastSecondSeen, episode.totalSeconds, episode.seen)
            }
            AnimePlayButton("$tag.play", onPlay)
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
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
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
            AnimeAction(
                icon = if (episode.fillermark) Icons.AutoMirrored.Filled.Label else Icons.AutoMirrored.Outlined.Label,
                description = stringResource(
                    if (episode.fillermark) AYMR.strings.action_remove_fillermark_episode else AYMR.strings.action_fillermark_episode,
                ),
                tag = "$tag.filler",
                tint = if (episode.fillermark) colors.tertiary else colors.onSurfaceVariant,
                onClick = onToggleFiller,
            )
            if (sourceId != LocalAnimeSource.ID) {
                AnimeDownloadButton(downloaded, queued, "$tag.download", onDownload)
            }
        }
    }
}

@Composable
internal fun AnimePlayButton(tag: String, onPlay: () -> Unit) {
    FilledTonalIconButton(onClick = onPlay, modifier = Modifier.testTag(tag)) {
        Icon(Icons.Filled.PlayArrow, stringResource(AYMR.strings.action_play))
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
    tag: String,
    onDownload: (ChapterDownloadAction) -> Unit,
) {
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
