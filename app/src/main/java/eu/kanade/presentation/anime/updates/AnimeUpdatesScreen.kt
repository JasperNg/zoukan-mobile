package eu.kanade.presentation.anime.updates

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.Badge
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.anime.components.AnimeAction
import eu.kanade.presentation.anime.components.AnimeCover
import eu.kanade.presentation.anime.components.AnimeDownloadButton
import eu.kanade.presentation.anime.components.AnimeEmpty
import eu.kanade.presentation.anime.components.EpisodeSeenButton
import eu.kanade.presentation.anime.components.EpisodeSelection
import eu.kanade.presentation.anime.components.EpisodeSelectionBar
import eu.kanade.presentation.anime.components.EpisodeTarget
import eu.kanade.presentation.anime.components.FillermarkBadge
import eu.kanade.presentation.anime.components.PlaybackProgress
import eu.kanade.presentation.anime.components.allowFillerDownloads
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.relativeDateText
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.tachiyomi.anime.ui.detail.EpisodeBatchAction
import eu.kanade.tachiyomi.anime.ui.updates.AnimeUpdatesScreenModel
import eu.kanade.tachiyomi.ui.home.HomeScreen
import tachiyomi.anime.domain.updates.model.UpdatesWithRelations
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.ListGroupHeader
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.components.material.PullRefresh
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.selectedBackground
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
    onBatch: (Set<Long>, EpisodeBatchAction) -> Unit,
    mediaSwitcher: @Composable () -> Unit = {},
) {
    val selection = remember { EpisodeSelection() }
    val allowFiller = allowFillerDownloads()
    val targets = remember(state.days) {
        state.days.values.flatten().flatMap { group ->
            group.episodes.map {
                EpisodeTarget(
                    id = it.episodeId,
                    bookmarked = it.bookmark,
                    local = it.sourceId == LocalAnimeSource.ID,
                    fillermarked = it.fillermark,
                )
            }
        }
    }
    BackHandler(selection.active, selection::clear)
    LaunchedEffect(selection.active) { HomeScreen.showBottomNav(!selection.active) }
    LaunchedEffect(targets) { selection.retain(targets) }
    Scaffold(
        modifier = modifier.testTag("anime.updates"),
        topBar = {
            Column {
                if (showTopBar || selection.active) {
                    AppBar(
                        title = stringResource(MR.strings.label_recent_updates),
                        actionModeCounter = selection.ids.size,
                        onCancelActionMode = selection::clear,
                        actionModeActions = {
                            AnimeAction(Icons.Outlined.SelectAll, stringResource(MR.strings.action_select_all), "anime.updates.selectAll") {
                                selection.selectAll(targets)
                            }
                        },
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
                if (!selection.active) mediaSwitcher()
            }
        },
        bottomBar = {
            EpisodeSelectionBar(selection, targets, state.downloaded, state.queue.keys, allowFiller, onBatch)
        },
        snackbarHost = { SnackbarHost(snackbarHost) },
    ) { padding ->
        PullRefresh(
            refreshing = refreshing,
            enabled = !refreshing && !selection.active,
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
                                selection = selection,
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
                                allowFillerDownloads = allowFiller,
                                selection = selection,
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

private val GroupCoverSize = 48.dp
private val GroupTitleSpacing = 12.dp

@Composable
private fun GroupHeader(
    group: AnimeUpdatesScreenModel.Group,
    expanded: Boolean,
    selection: EpisodeSelection,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
) {
    val leader = group.episodes.first()
    val ids = remember(group) { group.episodes.mapTo(mutableSetOf()) { it.episodeId } }
    val select = { selection.toggleGroup(ids) }
    Row(
        modifier = Modifier.fillMaxWidth().testTag("anime.updates.group.${group.key}")
            .selectedBackground(selection.ids.containsAll(ids))
            .combinedClickable(onClick = if (selection.active) select else onOpen, onLongClick = select)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(GroupTitleSpacing),
    ) {
        AnimeCover(leader.coverData, Modifier.size(GroupCoverSize).clip(MaterialTheme.shapes.small))
        Text(
            text = leader.mangaTitle,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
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
    allowFillerDownloads: Boolean,
    selection: EpisodeSelection,
    state: AnimeUpdatesScreenModel.State,
    onPlay: () -> Unit,
    onSeen: () -> Unit,
    onDownload: (ChapterDownloadAction) -> Unit,
) {
    val tag = "anime.updates.episode.${update.episodeId}"
    val select = { selection.toggle(update.episodeId) }
    val selected = update.episodeId in selection.ids
    Row(
        modifier = Modifier.fillMaxWidth().testTag(tag).selectedBackground(selected)
            .semantics { this.selected = selected }
            .combinedClickable(
                role = Role.Button,
                onClickLabel = if (selection.active) null else stringResource(AYMR.strings.action_play),
                onClick = if (selection.active) select else onPlay,
                onLongClick = select,
            )
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selection.active) {
            Checkbox(checked = selected, onCheckedChange = { select() }, modifier = Modifier.size(GroupCoverSize))
        } else {
            Spacer(Modifier.width(GroupCoverSize))
        }
        Column(
            modifier = Modifier.weight(1f).padding(start = GroupTitleSpacing, end = 4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (update.fillermark) FillermarkBadge()
                Text(
                    update.chapterName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (update.read) DISABLED_ALPHA else 1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            update.scanlator?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
            PlaybackProgress(update.lastPageRead, update.totalPages, update.read)
        }
        if (!selection.active) EpisodeSeenButton(update.read, "$tag.seen", onSeen)
        if (!selection.active && update.sourceId != LocalAnimeSource.ID) {
            AnimeDownloadButton(
                downloaded = update.episodeId in state.downloaded,
                queued = state.queue[update.episodeId],
                canStart = allowFillerDownloads || !update.fillermark,
                tag = "$tag.download",
                onDownload = onDownload,
            )
        }
    }
}
