package eu.kanade.tachiyomi.anime.ui.detail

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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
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

    protected fun emit(event: AnimeEvent) {
        channel.trySend(event)
    }

    protected fun notifyUser(message: StringResource) = emit(AnimeEvent.Message(message))

    protected fun reportError(error: Throwable) {
        error.rethrowIfFatal()
        logcat(LogPriority.ERROR, error)
        emit(AnimeEvent.Message(MR.strings.unknown_error, error.localizedMessage))
    }

    protected fun launchAction(onError: () -> Unit = {}, action: suspend () -> Unit) = ioCoroutineScope.launch {
        try {
            action()
        } catch (error: Throwable) {
            reportError(error)
            onError()
        }
    }
}

@Composable
internal fun rememberAnimeSnackbar(model: AnimeStateScreenModel<*>): SnackbarHostState {
    val host = remember(model) { SnackbarHostState() }
    val context = LocalContext.current
    val navigator = LocalNavigator.currentOrThrow
    LaunchedEffect(model, context, navigator) {
        model.events.collect { event ->
            when (event) {
                is AnimeEvent.Message -> launch {
                    host.showSnackbar(event.detail?.takeIf { it.isNotBlank() } ?: context.stringResource(event.text))
                }
                is AnimeEvent.Play ->
                    context.startActivity(AnimeRoutes.createPlayerIntent(context, event.animeId, event.episodeId))
                is AnimeEvent.Open -> {
                    val screen = AnimeScreen(event.animeId, event.fromSource)
                    if (event.replace) navigator.replace(screen) else navigator.push(screen)
                }
            }
        }
    }
    return host
}
