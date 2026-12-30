package eu.kanade.tachiyomi.anime.ui.browse

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.anime.browse.AnimeLanguageSheet
import eu.kanade.presentation.anime.browse.AnimeSourcesContent
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.TabContent
import eu.kanade.tachiyomi.anime.preferences.AnimePreferenceStore
import eu.kanade.tachiyomi.util.system.LocaleHelper
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.anime.domain.source.interactor.GetRemoteManga
import tachiyomi.core.common.preference.Preference
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal fun lastAnimeSource() = Injekt.get<AnimePreferenceStore>().getLong(Preference.appStateKey("last_used_source"), -1L)

@Composable
fun Screen.AnimeSourcesTabContent(): TabContent {
    val navigator = LocalNavigator.currentOrThrow
    val model = rememberScreenModel { AnimeSourcesScreenModel() }
    val state by model.state.collectAsState()
    var filtering by rememberSaveable { mutableStateOf(false) }
    return TabContent(
        titleRes = AYMR.strings.label_anime_sources,
        actions = persistentListOf(
            AppBar.Action(
                title = stringResource(MR.strings.action_global_search),
                icon = Icons.Outlined.TravelExplore,
                onClick = { navigator.push(AnimeGlobalSearchScreen()) },
            ),
            AppBar.Action(
                title = stringResource(MR.strings.action_filter),
                icon = Icons.Outlined.FilterList,
                onClick = { filtering = true },
            ),
        ),
    ) { padding, _ ->
        val lastUsed by remember { lastAnimeSource() }.collectAsState()
        AnimeSourcesContent(
            lastUsed = lastUsed,
            state = state,
            padding = padding,
            icon = model::icon,
            onClick = { navigator.push(BrowseAnimeSourceScreen(it)) },
            onLatest = { navigator.push(BrowseAnimeSourceScreen(it, GetRemoteManga.QUERY_LATEST)) },
            onPin = model::togglePin,
            onHide = model::toggleSource,
            onFilter = { filtering = true },
        )
        if (filtering) {
            AnimeLanguageSheet(
                languages = remember(state.sources) {
                    state.sources.map { it.lang }.distinct().sortedWith(LocaleHelper.comparator)
                },
                enabled = state.languages,
                onToggle = model::toggleLanguage,
                onDismiss = { filtering = false },
                sources = state.sources,
                hidden = state.hidden,
                onToggleSource = model::toggleSource,
            )
        }
    }
}
