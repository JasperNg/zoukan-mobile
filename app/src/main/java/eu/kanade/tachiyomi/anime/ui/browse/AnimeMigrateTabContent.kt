package eu.kanade.tachiyomi.anime.ui.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.TabContent
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import tachiyomi.anime.domain.manga.interactor.GetFavorites
import tachiyomi.anime.domain.source.model.Source
import tachiyomi.anime.domain.source.repository.SourceRepository
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.ListGroupHeader
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import eu.kanade.presentation.util.Screen as AppScreen

class AnimeMigrateScreenModel(
    repository: SourceRepository = Injekt.get(),
) : StateScreenModel<AnimeMigrateScreenModel.State>(State()) {

    data class State(
        val sources: List<Pair<Source, Long>>? = null,
        val error: String? = null,
    )

    init {
        screenModelScope.launch {
            repository.getSourcesWithFavoriteCount()
                .catch { mutableState.value = State(error = it.message ?: it.toString()) }
                .collect { rows ->
                    mutableState.value = State(
                        sources = rows.filter { it.second > 0 }.sortedWith(
                            compareByDescending<Pair<Source, Long>> { it.first.isStub }
                                .thenByDescending { it.second }
                                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.first.name },
                        ),
                    )
                }
        }
    }
}

@Composable
fun Screen.AnimeMigrateTabContent(): TabContent {
    val navigator = LocalNavigator.currentOrThrow
    val model = rememberScreenModel { AnimeMigrateScreenModel() }
    val state by model.state.collectAsState()
    return TabContent(titleRes = AYMR.strings.label_migration_anime) { padding, _ ->
        val rows = state.sources
        val error = state.error
        when {
            error != null -> EmptyScreen(error, Modifier.padding(padding))
            rows == null -> LoadingScreen()
            rows.isEmpty() -> EmptyScreen(MR.strings.source_empty_screen, Modifier.padding(padding))
            else -> LazyColumn(contentPadding = padding) {
                item { ListGroupHeader(stringResource(MR.strings.migration_selection_prompt)) }
                items(rows, key = { it.first.id }) { (source, count) ->
                    val name = source.visualName.ifBlank { source.id.toString() }
                    ListItem(
                        modifier = Modifier.clickable { navigator.push(AnimeMigrateEntriesScreen(source.id, name)) },
                        leadingContent = {
                            if (source.isStub) Icon(Icons.Outlined.Warning, null, tint = MaterialTheme.colorScheme.error)
                        },
                        trailingContent = { Text(count.toString(), style = MaterialTheme.typography.titleMedium) },
                    ) {
                        Text(if (source.isStub) stringResource(MR.strings.source_not_installed, name) else name)
                    }
                }
            }
        }
    }
}

private class AnimeMigrateEntriesScreen(private val sourceId: Long, private val name: String) : AppScreen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val entries by remember(sourceId) { Injekt.get<GetFavorites>().subscribe(sourceId) }
            .collectAsState(initial = null)
        Scaffold(
            topBar = { behavior ->
                AppBar(title = name, navigateUp = navigator::pop, scrollBehavior = behavior)
            },
        ) { padding ->
            val rows = entries
            when {
                rows == null -> LoadingScreen()
                rows.isEmpty() -> EmptyScreen(MR.strings.no_results_found, Modifier.padding(padding))
                else -> LazyColumn(contentPadding = padding) {
                    items(rows, key = { it.id }) { anime ->
                        ListItem(
                            modifier = Modifier.clickable { navigator.openAnime(anime) },
                            trailingContent = {
                                IconButton(onClick = { navigator.push(AnimeGlobalSearchScreen(anime.title)) }) {
                                    Icon(
                                        Icons.Outlined.TravelExplore,
                                        stringResource(MR.strings.action_global_search_query, anime.title),
                                    )
                                }
                            },
                        ) { Text(anime.title) }
                    }
                }
            }
        }
    }
}
