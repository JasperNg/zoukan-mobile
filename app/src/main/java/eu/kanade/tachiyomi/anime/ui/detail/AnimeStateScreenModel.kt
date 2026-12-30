package eu.kanade.tachiyomi.anime.ui.detail

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.util.ioCoroutineScope
import eu.kanade.tachiyomi.anime.ui.AnimeRoutes
import eu.kanade.tachiyomi.ui.player.ExternalIntents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR

// Some source extensions throw Error (e.g. a missing method) for unsupported features.
internal fun Throwable.rethrowIfFatal() {
    if (this is CancellationException || this is VirtualMachineError || this is ThreadDeath) throw this
}

internal sealed interface AnimeEvent {
    data class Message(val text: StringResource, val detail: String? = null) : AnimeEvent
    data class Play(val animeId: Long, val episodeId: Long) : AnimeEvent
    data class Open(val animeId: Long, val fromSource: Boolean = false, val replace: Boolean = false) : AnimeEvent
}

internal abstract class AnimeStateScreenModel<S>(initial: S) : StateScreenModel<S>(initial) {
    private val channel = Channel<AnimeEvent>(Channel.BUFFERED)
    val events = channel.receiveAsFlow()

    val externalPlayer by lazy { ExternalIntents() }

    fun play(animeId: Long, episodeId: Long) = emit(AnimeEvent.Play(animeId, episodeId))

    protected fun emit(event: AnimeEvent) {
        channel.trySend(event)
    }

    protected fun notifyUser(message: StringResource) = emit(AnimeEvent.Message(message))

    protected fun reportError(error: Throwable) {
        error.rethrowIfFatal()
        logcat(LogPriority.ERROR, error)
        emit(AnimeEvent.Message(MR.strings.unknown_error, error.localizedMessage))
    }

    protected fun launchAction(action: suspend () -> Unit) = ioCoroutineScope.launch {
        try {
            action()
        } catch (error: Throwable) {
            reportError(error)
        }
    }
}

/** Rebuild the entire subscription on retry, including any flows that failed during creation. */
internal class AnimeLoadObserver(
    scope: CoroutineScope,
    setError: (String?) -> Unit,
    observe: suspend () -> Unit,
) {
    private val attempts = MutableStateFlow(0)

    init {
        scope.launch {
            attempts.collectLatest {
                setError(null)
                try {
                    observe()
                } catch (error: Throwable) {
                    error.rethrowIfFatal()
                    logcat(LogPriority.ERROR, error)
                    setError(error.localizedMessage?.takeIf { it.isNotBlank() } ?: error.toString())
                }
            }
        }
    }

    fun retry() = attempts.update { it + 1 }
}

@Composable
internal fun rememberAnimeSnackbar(model: AnimeStateScreenModel<*>): SnackbarHostState {
    val host = remember(model) { SnackbarHostState() }
    val context = LocalContext.current
    val navigator = LocalNavigator.currentOrThrow
    val player = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.externalPlayer.onActivityResult(context, it.data)
    }
    LaunchedEffect(model, context, navigator) {
        model.events.collect { event ->
            when (event) {
                is AnimeEvent.Message -> launch {
                    host.showSnackbar(event.detail?.takeIf { it.isNotBlank() } ?: context.stringResource(event.text))
                }
                is AnimeEvent.Play -> AnimeRoutes.launchPlayer(
                    context,
                    event.animeId,
                    event.episodeId,
                    model.externalPlayer,
                    player::launch,
                )
                is AnimeEvent.Open -> {
                    val screen = AnimeScreen(event.animeId, event.fromSource)
                    if (event.replace) navigator.replace(screen) else navigator.push(screen)
                }
            }
        }
    }
    return host
}
