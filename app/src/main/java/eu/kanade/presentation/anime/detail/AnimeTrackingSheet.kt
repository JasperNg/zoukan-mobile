package eu.kanade.presentation.anime.detail

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.presentation.anime.components.AnimeAction
import eu.kanade.presentation.anime.components.AnimeConfirmDialog
import eu.kanade.presentation.anime.components.AnimeModalBottomSheet
import eu.kanade.presentation.anime.components.AnimeThumbnail
import eu.kanade.presentation.anime.components.rememberAnimeSheetState
import eu.kanade.tachiyomi.anime.ui.detail.AnimeMatch
import eu.kanade.tachiyomi.anime.ui.detail.AnimeTrackingScreenModel
import eu.kanade.tachiyomi.data.track.Tracker
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.track.model.Track
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun AnimeTrackingSheet(
    model: AnimeTrackingScreenModel,
    anime: Anime,
    tracks: List<Track>,
    lastSeen: Double,
    onSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    var query by rememberSaveable(anime.id) { mutableStateOf(anime.ogTitle) }
    var binding by remember { mutableStateOf<AnimeMatch?>(null) }
    var removing by remember { mutableStateOf<Track?>(null) }
    val searching = state.searching
    AnimeModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberAnimeSheetState(),
        modifier = Modifier.testTag("anime.tracking"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (searching != null) {
                AnimeAction(
                    Icons.AutoMirrored.Outlined.ArrowBack,
                    stringResource(MR.strings.action_bar_up_description),
                    "anime.tracking.back",
                    enabled = !state.busy,
                ) { model.select(null) }
            }
            Text(
                text = searching?.name ?: stringResource(MR.strings.pref_category_tracking),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            if (searching == null) {
                if (tracks.any { track -> state.accounts.any { it.id == track.trackerId } }) {
                    AnimeAction(
                        Icons.Outlined.Sync,
                        stringResource(SYMR.strings.pref_sync_now),
                        "anime.tracking.sync",
                        enabled = !state.busy,
                    ) { model.syncNow(lastSeen) }
                }
                AnimeAction(
                    Icons.Outlined.Settings,
                    stringResource(MR.strings.pref_category_tracking),
                    "anime.tracking.settings",
                    onClick = onSettings,
                )
            }
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.error?.let {
            Text(
                it.ifBlank { stringResource(MR.strings.unknown_error) },
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(16.dp),
            )
        }
        state.syncErrors.forEach { (account, reason) ->
            Text(
                stringResource(MR.strings.track_error, account, reason ?: stringResource(MR.strings.unknown_error)),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (state.synced) {
            Text(stringResource(KMR.strings.update_completed), modifier = Modifier.padding(horizontal = 16.dp))
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            if (searching == null) {
                if (state.accounts.isEmpty()) {
                    item {
                        Text(stringResource(KMR.strings.no_accounts_found))
                        TextButton(onClick = onSettings, modifier = Modifier.testTag("anime.tracking.login")) {
                            Text(stringResource(MR.strings.login))
                        }
                    }
                }
                items(state.accounts, key = { it.id }) { tracker ->
                    val track = tracks.firstOrNull { it.trackerId == tracker.id }
                    TrackerRow(
                        tracker = tracker,
                        track = track,
                        enabled = !state.busy,
                        onSearch = {
                            query = anime.ogTitle
                            model.select(tracker)
                            model.search(query)
                        },
                        onRemove = { removing = track },
                    )
                }
                items(tracks.filter { track -> state.accounts.none { it.id == track.trackerId } }) { track ->
                    TrackerRow(null, track, !state.busy, onSettings) { removing = track }
                }
            } else {
                item {
                    AnimeLookupField(
                        tag = "anime.tracking",
                        query = query,
                        enabled = !state.busy,
                        onChange = { query = it },
                        onSearch = { model.search(query) },
                    )
                }
                if (state.results?.isEmpty() == true && !state.busy) {
                    item { Text(stringResource(MR.strings.no_results_found)) }
                }
                items(state.results.orEmpty(), key = { it.remoteId }) { result ->
                    AnimeMatchRow(
                        title = result.title,
                        subtitle = result.episodes.takeIf { it > 0 }?.let { "$it ${stringResource(AYMR.strings.episodes)}" },
                        thumbnail = result.thumbnail,
                        sourceId = -1,
                        tag = "anime.tracking.result.${result.remoteId}",
                        enabled = !state.busy,
                    ) { binding = result }
                }
            }
        }
    }
    binding?.let { result ->
        AnimeConfirmDialog(
            title = stringResource(MR.strings.add_tracking),
            text = result.title,
            tag = "anime.tracking.bind",
            onDismiss = { binding = null },
        ) {
            binding = null
            model.bind(result)
        }
    }
    removing?.let { track ->
        AnimeConfirmDialog(
            title = stringResource(MR.strings.track_delete_title, track.title),
            text = stringResource(MR.strings.track_delete_text),
            tag = "anime.tracking.remove",
            onDismiss = { removing = null },
        ) {
            removing = null
            model.unlink(track.trackerId)
        }
    }
}

@Composable
private fun TrackerRow(
    tracker: Tracker?,
    track: Track?,
    enabled: Boolean,
    onSearch: () -> Unit,
    onRemove: () -> Unit,
) {
    val tag = "anime.tracking.account.${tracker?.id ?: track?.trackerId}"
    Row(
        modifier = Modifier.fillMaxWidth().testTag(tag)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(enabled = enabled, onClick = onSearch)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (tracker != null) Image(painterResource(tracker.getLogo()), null, Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)))
        Column(Modifier.weight(1f)) {
            Text(tracker?.name ?: stringResource(MR.strings.login), style = MaterialTheme.typography.titleMedium)
            if (track != null) {
                Text(track.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val count = track.totalEpisodes.takeIf { it > 0L }?.toString() ?: "?"
                Text(
                    "${track.lastEpisodeSeen.toLong()} / $count ${stringResource(AYMR.strings.episodes)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (track.totalEpisodes > 0) {
                    LinearProgressIndicator(
                        progress = { (track.lastEpisodeSeen / track.totalEpisodes).toFloat().coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
            }
        }
        if (track == null) {
            AnimeAction(Icons.Outlined.Add, stringResource(MR.strings.add_tracking), "$tag.add", enabled = enabled, onClick = onSearch)
        } else {
            AnimeAction(Icons.Outlined.LinkOff, stringResource(MR.strings.action_remove), "$tag.unlink", enabled = enabled, onClick = onRemove)
        }
    }
}

@Composable
internal fun AnimeLookupField(
    tag: String,
    query: String,
    enabled: Boolean,
    onChange: (String) -> Unit,
    onSearch: () -> Unit,
) {
    val focus = LocalFocusManager.current
    val submit = {
        focus.clearFocus()
        if (query.isNotBlank() && enabled) onSearch()
    }
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        label = { Text(stringResource(MR.strings.action_search)) },
        modifier = Modifier.fillMaxWidth().testTag("$tag.query"),
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit() }),
        trailingIcon = {
            AnimeAction(
                Icons.Outlined.Search,
                stringResource(MR.strings.action_search),
                "$tag.search",
                enabled = enabled && query.isNotBlank(),
                onClick = submit,
            )
        },
    )
}

@Composable
internal fun AnimeMatchRow(
    title: String,
    subtitle: String?,
    thumbnail: String?,
    sourceId: Long,
    tag: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().testTag(tag).clickable(enabled = enabled, onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AnimeThumbnail(thumbnail, sourceId, Modifier.width(46.dp).aspectRatio(2f / 3).clip(MaterialTheme.shapes.small))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
    }
}
