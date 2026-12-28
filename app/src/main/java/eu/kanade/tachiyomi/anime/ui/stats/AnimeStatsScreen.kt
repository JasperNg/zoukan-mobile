package eu.kanade.tachiyomi.anime.ui.stats

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.anime.stats.AnimeStatsContent
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.anime.data.track.AnimeTrackApi
import eu.kanade.tachiyomi.data.track.TrackerManager
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class AnimeStatsScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val model = rememberScreenModel { AnimeStatsScreenModel() }
        val state by model.state.collectAsState()
        val trackers = remember { Injekt.get<TrackerManager>() }
        Scaffold(
            topBar = { behavior ->
                AppBar(
                    title = stringResource(MR.strings.label_stats),
                    subtitle = stringResource(AYMR.strings.label_anime),
                    navigateUp = navigator::pop,
                    scrollBehavior = behavior,
                    actions = {
                        IconButton(onClick = model::refresh) {
                            Icon(Icons.Outlined.Refresh, stringResource(MR.strings.action_webview_refresh))
                        }
                    },
                )
            },
        ) { padding ->
            when (val current = state) {
                AnimeStatsScreenModel.State.Loading -> LoadingScreen()
                is AnimeStatsScreenModel.State.Failed -> EmptyScreen(current.message, Modifier.padding(padding))
                is AnimeStatsScreenModel.State.Stats -> AnimeStatsContent(current, padding) { id ->
                    if (id == AnimeTrackApi.SIMKL) "Simkl" else trackers.get(id)?.name ?: id.toString()
                }
            }
        }
    }
}
