package eu.kanade.presentation.anime.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.presentation.anime.components.AnimeAction
import eu.kanade.presentation.anime.components.AnimeModalBottomSheet
import eu.kanade.presentation.anime.components.rememberAnimeSheetState
import eu.kanade.tachiyomi.anime.ui.detail.AnimeMigrationScreenModel
import eu.kanade.tachiyomi.anime.ui.detail.MigrationPart
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.CheckboxItem
import tachiyomi.presentation.core.i18n.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AnimeMigrationSheet(
    model: AnimeMigrationScreenModel,
    anime: Anime,
    onDismiss: () -> Unit,
    onCompleted: (Long) -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf(anime.ogTitle) }
    var parts by rememberSaveable { mutableStateOf(MigrationPart.entries.toSet()) }
    val provider = state.selected
    val target = state.target
    LaunchedEffect(state.completed) { state.completed?.let(onCompleted) }
    AnimeModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberAnimeSheetState { !state.busy },
        modifier = Modifier.testTag("anime.migration"),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (provider != null) {
                AnimeAction(
                    Icons.AutoMirrored.Outlined.ArrowBack,
                    stringResource(MR.strings.action_bar_up_description),
                    "anime.migration.back",
                    enabled = !state.busy,
                    onClick = model::back,
                )
            }
            Text(provider?.name ?: stringResource(AYMR.strings.label_migration_anime), style = MaterialTheme.typography.titleLarge)
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.notice?.let { notice ->
                item { Text(state.error ?: stringResource(notice), color = MaterialTheme.colorScheme.error) }
            }
            when {
                provider == null -> {
                    item { Text(stringResource(MR.strings.label_sources), style = MaterialTheme.typography.titleSmall) }
                    items(state.providers, key = { it.id }) { source ->
                        Text(
                            "${source.name} · ${source.lang.uppercase()}",
                            modifier = Modifier.fillMaxWidth().testTag("anime.migration.source.${source.id}")
                                .clickable(enabled = !state.busy) { model.search(source, query, anime) }
                                .padding(vertical = 14.dp),
                        )
                    }
                }
                target == null -> {
                    item {
                        AnimeLookupField(
                            tag = "anime.migration",
                            query = query,
                            enabled = !state.busy,
                            onChange = { query = it },
                            onSearch = { model.search(provider, query, anime) },
                        )
                    }
                    if (state.results?.isEmpty() == true) {
                        item { Text(stringResource(MR.strings.no_results_found)) }
                    }
                    itemsIndexed(state.results.orEmpty()) { index, entry ->
                        AnimeMatchRow(
                            entry.title,
                            entry.author,
                            entry.thumbnailUrl,
                            provider.id,
                            "anime.migration.result.$index",
                            enabled = !state.busy,
                        ) { model.select(entry) }
                    }
                }
                else -> {
                    item {
                        AnimeMatchRow(
                            target.title,
                            target.author,
                            target.thumbnailUrl,
                            provider.id,
                            "anime.migration.target",
                            enabled = false,
                        ) { }
                    }
                    item { Text(stringResource(MR.strings.migration_dialog_what_to_include)) }
                    items(MigrationPart.entries) { part ->
                        val label = when (part) {
                            MigrationPart.Episodes -> AYMR.strings.episodes
                            MigrationPart.Categories -> MR.strings.categories
                            MigrationPart.Tracking -> MR.strings.pref_category_tracking
                            MigrationPart.Notes -> MR.strings.action_notes
                        }
                        CheckboxItem(stringResource(label), part in parts) {
                            if (!state.busy) parts = if (part in parts) parts - part else parts + part
                        }
                    }
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(
                                onClick = { model.confirm(anime, replace = false, parts) },
                                enabled = !state.busy,
                                modifier = Modifier.testTag("anime.migration.copy"),
                            ) { Text(stringResource(MR.strings.copy)) }
                            Button(
                                onClick = { model.confirm(anime, replace = true, parts) },
                                enabled = !state.busy,
                                modifier = Modifier.testTag("anime.migration.move"),
                            ) { Text(stringResource(MR.strings.migrate)) }
                        }
                    }
                }
            }
        }
    }
}
