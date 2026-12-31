package eu.kanade.presentation.anime.detail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import aniyomi.domain.anime.SeasonAnime
import coil3.Image
import eu.kanade.presentation.anime.components.AnimeAction
import eu.kanade.presentation.anime.components.AnimeBackdrop
import eu.kanade.presentation.anime.components.AnimeCover
import eu.kanade.presentation.anime.components.AnimeEmpty
import eu.kanade.presentation.anime.components.EpisodeListItem
import eu.kanade.presentation.anime.components.EpisodeSelection
import eu.kanade.presentation.anime.components.EpisodeSelectionBar
import eu.kanade.presentation.anime.components.EpisodeTarget
import eu.kanade.presentation.anime.components.allowFillerDownloads
import eu.kanade.presentation.anime.components.formatEpisodeNumber
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.tachiyomi.anime.ui.detail.AnimeDetails
import eu.kanade.tachiyomi.anime.ui.detail.AnimeScreenModel
import eu.kanade.tachiyomi.anime.ui.detail.EpisodeBatchAction
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.components.material.PullRefresh
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.source.local.entries.anime.LocalAnimeSource

internal enum class DetailAction { Favorite, Categories, Tracking, Web, Share, Info, Notes, Migrate, Merge, Episodes }

@Composable
internal fun AnimeDetailContent(
    state: AnimeScreenModel.State,
    fromSource: Boolean,
    snackbarHost: SnackbarHostState,
    onBack: () -> Unit,
    onCover: ((Image) -> Unit)?,
    onRefresh: () -> Unit,
    onAction: (DetailAction) -> Unit,
    onOpen: (Long) -> Unit,
    onSearch: (String) -> Unit,
    onPlay: (Long) -> Unit,
    onToggleSeen: (Long) -> Unit,
    onToggleBookmark: (Episode) -> Unit,
    onToggleFiller: (Episode) -> Unit,
    onDownload: (Long, ChapterDownloadAction) -> Unit,
    onBatch: (Set<Long>, EpisodeBatchAction) -> Unit,
    suggestions: @Composable () -> Unit,
) {
    val list = rememberLazyListState()
    val titleThreshold = with(LocalDensity.current) { 100.dp.roundToPx() }
    val collapsed by remember(titleThreshold) {
        derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > titleThreshold }
    }
    val showBackdrop by remember { derivedStateOf { list.firstVisibleItemIndex == 0 } }
    val details = state.details
    val selection = remember { EpisodeSelection() }
    val allowFiller = allowFillerDownloads()
    val targets = remember(details?.episodes) {
        details?.episodes.orEmpty().map {
            EpisodeTarget(
                id = it.id,
                bookmarked = it.bookmark,
                local = details?.data?.owner(it)?.source == LocalAnimeSource.ID,
                fillermarked = it.fillermark,
            )
        }
    }
    BackHandler(selection.active, selection::clear)
    LaunchedEffect(targets, details?.listPending) {
        if (details?.listPending == false) selection.retain(targets)
    }
    Scaffold(
        modifier = Modifier.testTag("anime.detail"),
        topBar = {
            AppBar(
                title = details?.anime?.title?.takeIf { collapsed },
                navigateUp = onBack,
                backgroundColor = if (!collapsed && details != null && !selection.active) Color.Transparent else null,
                actionModeCounter = selection.ids.size,
                onCancelActionMode = selection::clear,
                actionModeActions = {
                    AnimeAction(Icons.Outlined.SelectAll, stringResource(MR.strings.action_select_all), "anime.episodes.selectAll") {
                        selection.selectAll(targets)
                    }
                },
                actions = {
                    if (details != null) {
                        AnimeAction(
                            Icons.Outlined.Search,
                            stringResource(MR.strings.action_global_search),
                            "anime.detail.search",
                        ) { onSearch(details.anime.title) }
                        DetailMenu(details, onAction, onRefresh)
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHost) },
        bottomBar = {
            if (details != null) {
                EpisodeSelectionBar(selection, targets, details.downloaded, details.queue.keys, allowFiller, onBatch)
            }
        },
        floatingActionButton = {
            val next = details?.next
            if (!selection.active && details != null && !details.data.isSeasons && next != null) {
                val resume = next.lastSecondSeen > 0 || details.data.episodes.any { it.seen }
                val label = stringResource(if (resume) MR.strings.action_resume else MR.strings.action_start)
                ExtendedFloatingActionButton(
                    onClick = { onPlay(next.id) },
                    modifier = Modifier.testTag("anime.detail.resume"),
                    expanded = !collapsed,
                    icon = { Icon(Icons.Filled.PlayArrow, contentDescription = if (collapsed) label else null) },
                    text = { Text(label) },
                )
            }
        },
    ) { padding ->
        if (details == null) {
            Box(Modifier.fillMaxSize().padding(padding)) {
                if (state.loading) {
                    LoadingScreen()
                } else {
                    AnimeEmpty(stringResource(SYMR.strings.could_not_find_entry)) {
                        TextButton(onClick = onRefresh) { Text(stringResource(MR.strings.action_retry)) }
                    }
                }
            }
            return@Scaffold
        }
        val data = details.data
        val anime = data.anime
        val seasons = data.seasons
        if (showBackdrop) {
            val colors = MaterialTheme.colorScheme
            Box(
                Modifier.fillMaxWidth().height(padding.calculateTopPadding() + 166.dp)
                    .graphicsLayer { translationY = -list.firstVisibleItemScrollOffset.toFloat() },
            ) {
                AnimeBackdrop(anime, Modifier.matchParentSize().blur(7.dp))
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(
                            0f to colors.surface.copy(alpha = 0.45f),
                            0.55f to colors.surface.copy(alpha = 0.85f),
                            1f to colors.surface,
                        ),
                    ),
                )
            }
        }
        val direction = LocalLayoutDirection.current
        PullRefresh(
            refreshing = state.refreshing,
            enabled = !state.refreshing && !selection.active,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize().padding(
                start = padding.calculateStartPadding(direction),
                top = padding.calculateTopPadding(),
                end = padding.calculateEndPadding(direction),
            ),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().testTag("anime.detail.list"),
                state = list,
                contentPadding = PaddingValues(bottom = padding.calculateBottomPadding()),
            ) {
                item(key = "info") {
                    AnimeDetailHeader(
                        details = details,
                        trackingCount = state.tracks.size,
                        expanded = fromSource && !anime.favorite,
                        onCover = onCover,
                        onAction = onAction,
                        onOpen = onOpen,
                        onSearch = onSearch,
                    )
                }
                item(key = "suggestions") { suggestions() }
                if (state.listError || details.listPending) {
                    item(key = "pending") {
                        if (state.listError) {
                            AnimeEmpty(stringResource(MR.strings.unknown_error)) {
                                TextButton(onClick = onRefresh) { Text(stringResource(MR.strings.action_retry)) }
                            }
                        } else {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                    return@LazyColumn
                }
                stickyHeader(key = "section") {
                    Row(
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val count = if (data.isSeasons) seasons.size else details.episodes.size
                        Text(
                            text = pluralStringResource(
                                if (data.isSeasons) AYMR.plurals.anime_num_seasons else AYMR.plurals.anime_num_episodes,
                                count,
                                count,
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f)
                                .clickable(enabled = !data.isSeasons) { onAction(DetailAction.Episodes) }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                        if (!data.isSeasons) {
                            AnimeAction(
                                Icons.Outlined.FilterList,
                                stringResource(MR.strings.action_filter),
                                "anime.episodes.settings.open",
                                tint = if (details.filtered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            ) { onAction(DetailAction.Episodes) }
                        }
                    }
                }
                if (data.isSeasons) {
                    items(seasons, key = { it.id }, contentType = { "season" }) { season ->
                        AnimeSeasonItem(season) { onOpen(season.id) }
                    }
                } else {
                    items(details.episodes, key = { it.id }, contentType = { "episode" }) { episode ->
                        EpisodeListItem(
                            episode = episode,
                            selected = episode.id in selection.ids,
                            selecting = selection.active,
                            onSelect = { selection.toggle(episode.id) },
                            sourceId = data.owner(episode).source,
                            showNumber = anime.displayMode == Anime.EPISODE_DISPLAY_NUMBER,
                            showPreview = anime.showPreviews(),
                            showSummary = anime.showSummaries(),
                            allowFillerDownloads = allowFiller,
                            downloaded = episode.id in details.downloaded,
                            queued = details.queue[episode.id],
                            onPlay = { onPlay(episode.id) },
                            onToggleSeen = { onToggleSeen(episode.id) },
                            onToggleBookmark = { onToggleBookmark(episode) },
                            onToggleFiller = { onToggleFiller(episode) },
                            onDownload = { onDownload(episode.id, it) },
                        )
                    }
                }
                if (!state.refreshing && (data.empty || (!data.isSeasons && details.episodes.isEmpty()))) {
                    item(key = "empty") {
                        val message = when {
                            data.isSeasons -> AYMR.strings.no_seasons_error
                            data.empty -> AYMR.strings.no_episodes_error
                            else -> MR.strings.no_results_found
                        }
                        AnimeEmpty(stringResource(message)) {
                            if (data.empty) {
                                TextButton(onClick = onRefresh, modifier = Modifier.testTag("anime.detail.retry")) {
                                    Text(stringResource(MR.strings.action_retry))
                                }
                            } else {
                                TextButton(onClick = { onAction(DetailAction.Episodes) }) {
                                    Text(stringResource(MR.strings.action_filter))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailMenu(details: AnimeDetails, onAction: (DetailAction) -> Unit, onRefresh: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        AnimeAction(
            Icons.Outlined.MoreVert,
            stringResource(MR.strings.action_menu_overflow_description),
            "anime.detail.more",
        ) { expanded = true }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            val items = buildList {
                if (details.anime.favorite) {
                    add(DetailAction.Categories to MR.strings.action_move_category)
                    add(DetailAction.Info to SYMR.strings.action_edit_info)
                }
                add(DetailAction.Notes to MR.strings.action_edit_notes)
                if (details.data.isMerged) {
                    add(DetailAction.Merge to SYMR.strings.merge_settings)
                } else if (details.anime.favorite) {
                    add(DetailAction.Migrate to MR.strings.action_migrate)
                }
            }
            items.forEach { (action, title) ->
                DropdownMenuItem(
                    text = { Text(stringResource(title)) },
                    modifier = Modifier.testTag("anime.detail.menu.$action"),
                    onClick = {
                        expanded = false
                        onAction(action)
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(MR.strings.action_webview_refresh)) },
                modifier = Modifier.testTag("anime.detail.refresh"),
                onClick = {
                    expanded = false
                    onRefresh()
                },
            )
        }
    }
}

@Composable
private fun AnimeSeasonItem(season: SeasonAnime, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().testTag("anime.season.${season.id}").clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimeCover(season.anime, Modifier.width(56.dp).aspectRatio(2f / 3).clip(MaterialTheme.shapes.small))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (season.anime.seasonNumber >= 0) {
                Text(
                    stringResource(AYMR.strings.display_mode_season, formatEpisodeNumber(season.anime.seasonNumber)),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            Text(season.anime.title, style = MaterialTheme.typography.titleMedium)
            if (season.totalCount > 0) {
                Text(
                    "${stringResource(AYMR.strings.episodes)} · ${season.seenCount} / ${season.totalCount}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
