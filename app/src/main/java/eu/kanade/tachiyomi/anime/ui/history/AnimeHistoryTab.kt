package eu.kanade.tachiyomi.anime.ui.history

import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cafe.adriel.voyager.navigator.tab.LocalTabNavigator
import cafe.adriel.voyager.navigator.tab.TabOptions
import eu.kanade.presentation.anime.components.AnimeLoadRetrySnackbar
import eu.kanade.presentation.anime.components.AnimeTabLoadError
import eu.kanade.presentation.anime.history.AnimeHistoryScreen
import eu.kanade.presentation.util.Tab
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.anime.ui.detail.AnimeScreen
import eu.kanade.tachiyomi.anime.ui.detail.rememberAnimeSnackbar
import kotlinx.coroutines.flow.MutableSharedFlow
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

data object AnimeHistoryTab : Tab {
    private fun readResolve(): Any = AnimeHistoryTab
    internal val resumeLast = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override val options: TabOptions
        @Composable
        get() = TabOptions(
            index = 2u,
            title = stringResource(MR.strings.label_recent_manga),
            icon = rememberAnimatedVectorPainter(
                AnimatedImageVector.animatedVectorResource(R.drawable.anim_history_enter),
                LocalTabNavigator.current.current.key == key,
            ),
        )

    override suspend fun onReselect(navigator: Navigator) = resumeLast.emit(Unit)

    @Composable
    override fun Content() = AnimeHistoryContent()
}

/** Can also be hosted under the unified history tabs with their own toolbar and query. */
@Composable
fun AnimeHistoryContent(
    modifier: Modifier = Modifier,
    showTopBar: Boolean = true,
    searchQuery: String? = null,
    mediaSwitcher: @Composable () -> Unit = {},
) {
    val model = AnimeHistoryTab.rememberScreenModel { AnimeHistoryScreenModel() }
    val navigator = LocalNavigator.currentOrThrow
    val state by model.state.collectAsStateWithLifecycle()
    val current by rememberUpdatedState(state)
    LaunchedEffect(searchQuery, showTopBar) {
        if (!showTopBar) model.search(searchQuery)
    }
    LaunchedEffect(model) {
        AnimeHistoryTab.resumeLast.collect {
            current.days.values.firstOrNull()?.firstOrNull()?.let(model::resume)
        }
    }
    val host = rememberAnimeSnackbar(model)
    val error = state.loadError
    if (error != null && state.days.isEmpty()) {
        AnimeTabLoadError(
            message = error,
            onRetry = model::retry,
            modifier = modifier.testTag("anime.history"),
            title = if (showTopBar) stringResource(MR.strings.label_recent_manga) else null,
            mediaSwitcher = mediaSwitcher,
        )
        return
    }
    AnimeLoadRetrySnackbar(error, host, model::retry)
    AnimeHistoryScreen(
        mediaSwitcher = mediaSwitcher,
        state = state,
        modifier = modifier,
        showTopBar = showTopBar,
        snackbarHost = host,
        onSearch = model::search,
        onOpen = { navigator.push(AnimeScreen(it)) },
        onResume = model::resume,
        onRemove = model::remove,
    )
}
