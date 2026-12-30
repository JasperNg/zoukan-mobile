package eu.kanade.presentation.anime.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.anime.components.AnimeModalBottomSheet
import eu.kanade.tachiyomi.anime.ui.browse.AnimeFeedScreenModel
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.util.system.LocaleHelper
import tachiyomi.anime.domain.source.model.SavedSearch
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.ListGroupHeader
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun AnimeFeedPicker(
    state: AnimeFeedScreenModel.State,
    sources: List<AnimeCatalogueSource>,
    onSource: (AnimeCatalogueSource) -> Unit,
    onAdd: (AnimeCatalogueSource, SavedSearch?) -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    val selected = state.selected
    val context = LocalContext.current
    AnimeModalBottomSheet(onDismissRequest = onDismiss) {
        if (selected == null) {
            ListGroupHeader(stringResource(AYMR.strings.label_anime_sources))
            LazyColumn {
                if (sources.isEmpty()) {
                    item { Text(stringResource(MR.strings.source_empty_screen), Modifier.padding(16.dp)) }
                }
                items(sources, key = { it.id }) { source ->
                    ListItem(
                        modifier = Modifier.clickable { onSource(source) },
                        supportingContent = { Text(LocaleHelper.getSourceDisplayName(source.lang, context)) },
                    ) { Text(source.name) }
                }
            }
        } else {
            ListItem(
                leadingContent = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(MR.strings.action_cancel))
                    }
                },
            ) { Text(selected.name, style = MaterialTheme.typography.titleMedium) }
            if (state.searches == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                return@AnimeModalBottomSheet
            }
            LazyColumn {
                items(listOf(null) + state.searches) { search ->
                    val exists = state.contains(selected.id, search?.id)
                    ListItem(
                        modifier = Modifier.clickable(enabled = !exists) { onAdd(selected, search) },
                        trailingContent = { Icon(if (exists) Icons.Outlined.Check else Icons.Outlined.Add, null) },
                    ) {
                        val fallback = if (selected.supportsLatest) MR.strings.latest else MR.strings.popular
                        Text(search?.name ?: stringResource(fallback))
                    }
                }
            }
        }
    }
}
