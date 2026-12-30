package eu.kanade.tachiyomi.anime.ui.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import coil3.compose.AsyncImage
import eu.kanade.presentation.anime.components.AnimeCover
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.TabContent
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.ui.home.HomeScreen
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import tachiyomi.anime.domain.manga.interactor.GetFavorites
import tachiyomi.anime.domain.source.model.Source
import tachiyomi.anime.domain.source.repository.SourceRepository
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.ListGroupHeader
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.EmptyScreenAction
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.source.local.entries.anime.LocalAnimeSource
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
    val scope = rememberCoroutineScope()
    val extensions = remember { Injekt.get<AnimeExtensionManager>() }
    return TabContent(titleRes = AYMR.strings.label_migration_anime) { padding, _ ->
        val rows = state.sources
        val error = state.error
        when {
            error != null -> EmptyScreen(error, Modifier.padding(padding))
            rows == null -> LoadingScreen()
            rows.isEmpty() -> EmptyScreen(
                KMR.strings.anime_migration_empty,
                Modifier.padding(padding),
                actions = persistentListOf(
                    EmptyScreenAction(AYMR.strings.label_anime_library, Icons.Outlined.VideoLibrary) {
                        scope.launch { HomeScreen.openTab(HomeScreen.Tab.AnimeLib()) }
                    },
                ),
            )
            else -> LazyColumn(contentPadding = padding) {
                item { ListGroupHeader(stringResource(MR.strings.migration_selection_prompt)) }
                items(rows, key = { it.first.id }) { (source, count) ->
                    val name = source.visualName.ifBlank { source.id.toString() }
                    ListItem(
                        modifier = Modifier.clickable { navigator.push(AnimeMigrateEntriesScreen(source.id, name)) },
                        leadingContent = {
                            if (source.isStub) {
                                Icon(Icons.Outlined.Warning, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.error)
                            } else {
                                AsyncImage(
                                    model = if (source.id == LocalAnimeSource.ID) {
                                        R.mipmap.ic_local_source
                                    } else {
                                        extensions.getAppIconForSource(source.id) ?: R.mipmap.ic_default_source
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(40.dp),
                                )
                            }
                        },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Badge(containerColor = MaterialTheme.colorScheme.secondaryContainer) {
                                    Text(count.toString(), color = MaterialTheme.colorScheme.onSecondaryContainer)
                                }
                                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null)
                            }
                        },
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
                            leadingContent = {
                                AnimeCover(anime, Modifier.size(40.dp).clip(MaterialTheme.shapes.extraSmall))
                            },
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
