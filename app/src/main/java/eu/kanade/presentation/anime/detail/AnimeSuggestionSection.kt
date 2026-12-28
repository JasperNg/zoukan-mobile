package eu.kanade.presentation.anime.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.presentation.anime.components.AnimeThumbnail
import eu.kanade.tachiyomi.anime.ui.detail.AnimeSuggestion
import eu.kanade.tachiyomi.anime.ui.detail.AnimeSuggestions
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.track.model.Track
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.components.ListGroupHeader
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun AnimeSuggestionSection(
    anime: Anime,
    tracks: List<Track>,
    suggestions: AnimeSuggestions,
    initiallyExpanded: Boolean,
    onRelated: (AnimeSuggestion) -> Unit,
    onGlobalSearch: (String) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    val state by suggestions.state.collectAsStateWithLifecycle()
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().testTag("anime.suggestions")
                .clickable { expanded = !expanded }.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(KMR.strings.pref_source_related_mangas),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
        }
        if (expanded) {
            LaunchedEffect(anime.id, tracks) { suggestions.load(anime, tracks) }
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (state.related.isNotEmpty()) {
                SuggestionRow("related", state.related, onRelated)
            }
            if (state.recommended.isNotEmpty()) {
                ListGroupHeader(stringResource(SYMR.strings.rec_group_tracker))
                SuggestionRow("recommended", state.recommended) { onGlobalSearch(it.title) }
            }
            if (state.related.isEmpty() && state.recommended.isEmpty() && !state.loading) {
                Text(
                    stringResource(SYMR.strings.rec_no_results),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            Row(Modifier.padding(horizontal = 8.dp)) {
                TextButton(
                    onClick = { onGlobalSearch(anime.title) },
                    modifier = Modifier.testTag("anime.suggestions.search"),
                ) { Text(stringResource(MR.strings.action_global_search)) }
                if (state.failed && !state.loading) {
                    TextButton(onClick = { suggestions.load(anime, tracks, force = true) }) {
                        Text(stringResource(MR.strings.action_retry))
                    }
                }
            }
        }
    }
}

@Composable
private fun SuggestionRow(tag: String, suggestions: List<AnimeSuggestion>, onClick: (AnimeSuggestion) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(suggestions) { index, suggestion ->
            Column(
                modifier = Modifier.width(106.dp).clip(MaterialTheme.shapes.small)
                    .testTag("anime.suggestions.$tag.$index").clickable { onClick(suggestion) },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AnimeThumbnail(
                    suggestion.thumbnail,
                    suggestion.sourceId,
                    Modifier.fillMaxWidth().aspectRatio(2f / 3).clip(MaterialTheme.shapes.small),
                )
                Text(suggestion.title, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
