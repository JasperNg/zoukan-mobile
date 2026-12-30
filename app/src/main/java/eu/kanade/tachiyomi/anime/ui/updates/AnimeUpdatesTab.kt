package eu.kanade.tachiyomi.anime.ui.updates

import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cafe.adriel.voyager.navigator.tab.LocalTabNavigator
import cafe.adriel.voyager.navigator.tab.TabOptions
import eu.kanade.presentation.anime.components.animeLibraryRefreshing
import eu.kanade.presentation.anime.updates.AnimeUpdatesScreen
import eu.kanade.presentation.util.Tab
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.anime.data.library.AnimeLibraryUpdateJob
import eu.kanade.tachiyomi.anime.ui.AnimeRoutes
import eu.kanade.tachiyomi.anime.ui.detail.AnimeScreen
import eu.kanade.tachiyomi.anime.ui.detail.rememberAnimeSnackbar
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

data object AnimeUpdatesTab : Tab {
    private fun readResolve(): Any = AnimeUpdatesTab

    override val options: TabOptions
        @Composable
        get() = TabOptions(
            index = 1u,
            title = stringResource(MR.strings.label_recent_updates),
            icon = rememberAnimatedVectorPainter(
                AnimatedImageVector.animatedVectorResource(R.drawable.anim_updates_enter),
                LocalTabNavigator.current.current.key == key,
            ),
        )

    override suspend fun onReselect(navigator: Navigator) {
        AnimeRoutes.animeDownloadQueueScreen?.invoke()?.let { navigator.push(it) }
    }

    @Composable
    override fun Content() = AnimeUpdatesContent()
}

/** Use showTopBar = false inside a unified updates tab that owns its toolbar. */
@Composable
fun AnimeUpdatesContent(
    modifier: Modifier = Modifier,
    showTopBar: Boolean = true,
    mediaSwitcher: @Composable () -> Unit = {},
) {
    val model = AnimeUpdatesTab.rememberScreenModel { AnimeUpdatesScreenModel() }
    val context = LocalContext.current
    val navigator = LocalNavigator.currentOrThrow
    val state by model.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(model) {
        model.shown()
        onPauseOrDispose { }
    }
    AnimeUpdatesScreen(
        mediaSwitcher = mediaSwitcher,
        state = state,
        modifier = modifier,
        showTopBar = showTopBar,
        snackbarHost = rememberAnimeSnackbar(model),
        refreshing = animeLibraryRefreshing(),
        onRefresh = { AnimeLibraryUpdateJob.startNow(context) },
        onToggleGroup = model::toggleGroup,
        onOpen = { navigator.push(AnimeScreen(it)) },
        onPlay = { animeId, episodeId ->
            context.startActivity(AnimeRoutes.createPlayerIntent(context, animeId, episodeId))
        },
        onSeen = model::toggleSeen,
        onBatch = model::applySelection,
        onDownload = model::download,
    )
}
