package eu.kanade.presentation.anime.browse

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.anime.components.AnimeModalBottomSheet
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.util.system.LocaleHelper
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.ListGroupHeader
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.source.local.entries.anime.LocalAnimeSource

@Composable
internal fun AnimeLanguageSheet(
    languages: List<String>,
    enabled: Set<String>,
    onToggle: (String) -> Unit,
    onDismiss: () -> Unit,
    sources: List<AnimeCatalogueSource> = emptyList(),
    hidden: Set<String> = emptySet(),
    onToggleSource: (Long) -> Unit = {},
) {
    val context = LocalContext.current
    AnimeModalBottomSheet(onDismissRequest = onDismiss) {
        ListGroupHeader(stringResource(MR.strings.action_filter))
        val grouped = remember(sources) { sources.groupBy { it.lang } }
        LazyColumn {
            if (languages.isEmpty()) {
                item { Text(stringResource(MR.strings.source_filter_empty_screen), Modifier.padding(16.dp)) }
            }
            languages.forEach { language ->
                val active = language in enabled
                item(key = language) {
                    ListItem(
                        modifier = Modifier.toggleable(active, role = Role.Switch) { onToggle(language) },
                        content = { Text(LocaleHelper.getSourceDisplayName(language, context)) },
                        trailingContent = { Switch(checked = active, onCheckedChange = null) },
                    )
                }
                items(grouped[language].orEmpty(), key = { it.id }) { source ->
                    val local = source is LocalAnimeSource
                    val visible = source.id.toString() !in hidden
                    ListItem(
                        modifier = Modifier.padding(start = 24.dp)
                            .toggleable(visible, enabled = active || local, role = Role.Checkbox) {
                                onToggleSource(source.id)
                            },
                        content = { Text(source.name) },
                        trailingContent = { Checkbox(visible, onCheckedChange = null, enabled = active || local) },
                    )
                }
            }
        }
    }
}
