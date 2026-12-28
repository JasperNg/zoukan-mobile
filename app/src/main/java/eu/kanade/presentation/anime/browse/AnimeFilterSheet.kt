package eu.kanade.presentation.anime.browse

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.ui.browse.source.browse.AutoCompleteItem
import kotlinx.collections.immutable.toImmutableList
import tachiyomi.core.common.preference.TriState
import tachiyomi.i18n.MR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.components.CheckboxItem
import tachiyomi.presentation.core.components.CollapsibleBox
import tachiyomi.presentation.core.components.HeadingItem
import tachiyomi.presentation.core.components.SelectItem
import tachiyomi.presentation.core.components.SortItem
import tachiyomi.presentation.core.components.TextItem
import tachiyomi.presentation.core.components.TriStateItem
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun AnimeFilterSheet(
    filters: AnimeFilterList,
    query: String,
    onQueryChange: (String) -> Unit,
    onReset: () -> Unit,
    onSave: () -> Unit,
    onFilter: () -> Unit,
    onDismiss: () -> Unit,
) {
    AdaptiveSheet(onDismissRequest = onDismiss) {
        Column {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onReset) { Text(stringResource(MR.strings.action_reset)) }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onSave) { Icon(Icons.Outlined.Save, stringResource(SYMR.strings.save_search)) }
                Button(onClick = onFilter) { Text(stringResource(MR.strings.action_filter)) }
            }
            HorizontalDivider()
            key(System.identityHashCode(filters)) {
                LazyColumn {
                    item {
                        OutlinedTextField(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            value = query,
                            onValueChange = onQueryChange,
                            label = { Text(stringResource(MR.strings.action_search_hint)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { onFilter() }),
                        )
                    }
                    items(filters) { FilterItem(it) }
                }
            }
        }
    }
}

// Each extension supplies its own mutable filter subclasses. Bind controls to the draft's original
// instances so getSearchAnime receives the types the extension expects, including nested groups.
@Composable
private fun <T> AnimeFilter<T>.bind(content: @Composable (T, (T) -> Unit) -> Unit) {
    var current by remember { mutableStateOf(state) }
    content(current) {
        current = it
        state = it
    }
}

@Composable
private fun FilterItem(filter: AnimeFilter<*>) {
    when (filter) {
        is AnimeFilter.AutoComplete -> filter.bind { state, change ->
            AutoCompleteItem(
                name = filter.name,
                state = state.toImmutableList(),
                hint = filter.hint,
                values = filter.values.toImmutableList(),
                skipAutoFillTags = filter.skipAutoFillTags.toImmutableList(),
                validPrefixes = filter.validPrefixes.toImmutableList(),
                onChange = change,
            )
        }
        is AnimeFilter.Header -> HeadingItem(filter.name)
        is AnimeFilter.Separator -> HorizontalDivider()
        is AnimeFilter.CheckBox -> filter.bind { state, change ->
            CheckboxItem(label = filter.name, checked = state) { change(!state) }
        }
        is AnimeFilter.TriState -> filter.bind { state, change ->
            val mode = when (state) {
                AnimeFilter.TriState.STATE_INCLUDE -> TriState.ENABLED_IS
                AnimeFilter.TriState.STATE_EXCLUDE -> TriState.ENABLED_NOT
                else -> TriState.DISABLED
            }
            TriStateItem(label = filter.name, state = mode) {
                change(
                    when (mode.next()) {
                        TriState.DISABLED -> AnimeFilter.TriState.STATE_IGNORE
                        TriState.ENABLED_IS -> AnimeFilter.TriState.STATE_INCLUDE
                        TriState.ENABLED_NOT -> AnimeFilter.TriState.STATE_EXCLUDE
                    },
                )
            }
        }
        is AnimeFilter.Text -> filter.bind { state, change ->
            TextItem(label = filter.name, value = state) { change(it) }
        }
        is AnimeFilter.Select<*> -> filter.bind { state, change ->
            SelectItem(label = filter.name, options = filter.values, selectedIndex = state) { change(it) }
        }
        is AnimeFilter.Sort -> filter.bind { state, change ->
            CollapsibleBox(heading = filter.name, startExpanded = true) {
                Column {
                    filter.values.forEachIndexed { index, item ->
                        val ascending = state?.ascending?.takeIf { index == state.index }
                        SortItem(
                            label = item,
                            sortDescending = ascending?.not(),
                            onClick = {
                                change(AnimeFilter.Sort.Selection(index, ascending?.not() ?: state?.ascending ?: true))
                            },
                        )
                    }
                }
            }
        }
        is AnimeFilter.Group<*> -> CollapsibleBox(heading = filter.name, startExpanded = true) {
            Column { filter.state.filterIsInstance<AnimeFilter<*>>().forEach { FilterItem(it) } }
        }
    }
}
