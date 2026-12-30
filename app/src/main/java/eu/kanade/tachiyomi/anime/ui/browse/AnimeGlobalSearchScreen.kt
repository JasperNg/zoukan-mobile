package eu.kanade.tachiyomi.anime.ui.browse

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.anime.browse.AnimePreviewRow
import eu.kanade.presentation.components.SearchToolbar
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.util.system.LocaleHelper
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen

class AnimeGlobalSearchScreen(private val query: String = "") : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val model = rememberScreenModel { AnimeGlobalSearchScreenModel(query) }
        val state by model.state.collectAsState()
        val results = state.results
        Scaffold(
            topBar = { behavior ->
                SearchToolbar(
                    searchQuery = state.input,
                    onChangeSearchQuery = model::editQuery,
                    onSearch = model::search,
                    placeholderText = stringResource(MR.strings.action_global_search_hint),
                    onClickCloseSearch = navigator::pop,
                    scrollBehavior = behavior,
                )
            },
        ) { padding ->
            when {
                state.query.isEmpty() -> EmptyScreen(MR.strings.action_global_search_hint, Modifier.padding(padding))
                results == null -> LoadingScreen()
                results.isEmpty() -> EmptyScreen(MR.strings.source_empty_screen, Modifier.padding(padding))
                else -> key(state.query) {
                    val context = LocalContext.current
                    LazyColumn(contentPadding = padding) {
                        items(results, key = { it.source.id }) { (source, preview) ->
                            AnimePreviewRow(
                                title = source.name,
                                subtitle = LocaleHelper.getSourceDisplayName(source.lang, context),
                                source = source,
                                preview = preview,
                                onOpen = { navigator.push(BrowseAnimeSourceScreen(source.id, state.query)) },
                                onAnime = { navigator.openAnime(it, fromSource = true) },
                                onRetry = { model.retry(source) },
                            )
                        }
                    }
                }
            }
        }
    }
}
