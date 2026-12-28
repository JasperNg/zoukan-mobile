package eu.kanade.presentation.anime.updates

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Badge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.anime.components.AnimeAction
import eu.kanade.presentation.anime.components.AnimeCover
import eu.kanade.presentation.anime.components.AnimeDownloadButton
import eu.kanade.presentation.anime.components.AnimeEmpty
import eu.kanade.presentation.anime.components.AnimePlayButton
import eu.kanade.presentation.anime.components.EpisodeSeenButton
import eu.kanade.presentation.anime.components.PlaybackProgress
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.relativeDateText
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.tachiyomi.anime.ui.updates.AnimeUpdatesScreenModel
import tachiyomi.anime.domain.updates.model.UpdatesWithRelations
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.ListGroupHeader
import tachiyomi.presentation.core.components.material.PullRefresh
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.source.local.entries.anime.LocalAnimeSource

@Composable
internal fun AnimeUpdatesScreen(
    state: AnimeUpdatesScreenModel.State,
    modifier: Modifier,
    showTopBar: Boolean,
    snackbarHost: SnackbarHostState,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onToggleGroup: (String) -> Unit,
    onOpen: (Long) -> Unit,
    onPlay: (Long, Long) -> Unit,
    onSeen: (Long) -> Unit,
    onDownload: (Long, ChapterDownloadAction) -> Unit,
    mediaSwitcher: @Composable () -> Unit = {},
) {
    Scaffold(
        modifier = modifier.testTag("anime.updates"),
        topBar = {
            Column {
                if (showTopBar) {
                    AppBar(
                        title = stringResource(MR.strings.label_recent_updates),
                        actions = {
                            AnimeAction(
                                Icons.Outlined.Refresh,
                                stringResource(MR.strings.action_update_library),
                                "anime.updates.refresh",
                                enabled = !refreshing,
                                onClick = onRefresh,
                            )
                        },
                    )
                }
                mediaSwitcher()
            }
        },
        snackbarHost = { SnackbarHost(snackbarHost) },
    ) { padding ->
        PullRefresh(
            refreshing = refreshing,
            enabled = !refreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().testTag("anime.updates.list"),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                if (state.days.isEmpty()) {
                    item {
                        Column(Modifier.fillParentMaxSize()) {
                            if (state.loading) {
                                LoadingScreen()
                            } else {
                                AnimeEmpty(stringResource(MR.strings.information_no_recent)) {
                                    TextButton(onClick = onRefresh, enabled = !refreshing) {
                                        Text(stringResource(MR.strings.action_update_library))
                                    }
                                }
                            }
                        }
                    }
                }
                state.days.forEach { (day, groups) ->
                    item(key = day.toString(), contentType = "date") {
                        ListGroupHeader(text = relativeDateText(day), count = groups.sumOf { it.episodes.size })
                    }
                    groups.forEach { group ->
                        val expanded = group.key in state.expanded
                        item(key = group.key, contentType = "series") {
                            GroupHeader(
                                group = group,
                                expanded = expanded,
                                onOpen = { onOpen(group.animeId) },
                                onToggle = { onToggleGroup(group.key) },
                            )
                        }
                        items(
                            items = if (expanded) group.episodes else group.episodes.take(1),
                            key = { "${group.key}-${it.episodeId}" },
                            contentType = { "episode" },
                        ) { update ->
                            UpdateRow(
                                update = update,
                                state = state,
                                onPlay = { onPlay(update.animeId, update.episodeId) },
                                onSeen = { onSeen(update.episodeId) },
                                onDownload = { onDownload(update.episodeId, it) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupHeader(
    group: AnimeUpdatesScreenModel.Group,
    expanded: Boolean,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
) {
    val leader = group.episodes.first()
    Row(
        modifier = Modifier.fillMaxWidth().testTag("anime.updates.group.${group.key}")
            .clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AnimeCover(leader.coverData, Modifier.width(42.dp).aspectRatio(2f / 3).clip(MaterialTheme.shapes.small))
        Text(
            text = leader.mangaTitle,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (group.episodes.size > 1) {
            Badge(containerColor = MaterialTheme.colorScheme.secondaryContainer) { Text(group.episodes.size.toString()) }
            AnimeAction(
                icon = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                description = stringResource(if (expanded) MR.strings.manga_info_collapse else MR.strings.manga_info_expand),
                tag = "anime.updates.expand.${group.key}",
                onClick = onToggle,
            )
        }
    }
}

@Composable
private fun UpdateRow(
    update: UpdatesWithRelations,
    state: AnimeUpdatesScreenModel.State,
    onPlay: () -> Unit,
    onSeen: () -> Unit,
    onDownload: (ChapterDownloadAction) -> Unit,
) {
    val tag = "anime.updates.episode.${update.episodeId}"
    Row(
        modifier = Modifier.fillMaxWidth().testTag(tag).clickable(onClick = onPlay)
            .padding(start = 12.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AnimePlayButton("$tag.play", onPlay)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                update.chapterName,
                style = MaterialTheme.typography.bodyMedium,
                color = if (update.read) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            update.scanlator?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
            PlaybackProgress(update.lastPageRead, update.totalPages, update.read)
        }
        EpisodeSeenButton(update.read, "$tag.seen", onSeen)
        if (update.sourceId != LocalAnimeSource.ID) {
            AnimeDownloadButton(
                downloaded = update.episodeId in state.downloaded,
                queued = state.queue[update.episodeId],
                tag = "$tag.download",
                onDownload = onDownload,
            )
        }
    }
}
