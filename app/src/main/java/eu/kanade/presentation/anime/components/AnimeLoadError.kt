package eu.kanade.presentation.anime.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import eu.kanade.presentation.components.AppBar
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.EmptyScreenAction

@Composable
internal fun AnimeLoadError(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    EmptyScreen(
        message = message,
        modifier = modifier,
        actions = persistentListOf(EmptyScreenAction(MR.strings.action_retry, Icons.Outlined.Refresh, onRetry)),
    )
}

@Composable
internal fun AnimeTabLoadError(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier,
    title: String?,
    mediaSwitcher: @Composable () -> Unit,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            Column {
                if (title != null) AppBar(title = title)
                mediaSwitcher()
            }
        },
    ) { padding ->
        AnimeLoadError(message, onRetry, Modifier.padding(padding))
    }
}

// Keep already loaded rows usable after a later observation fails.
@Composable
internal fun AnimeLoadRetrySnackbar(error: String?, host: SnackbarHostState, onRetry: () -> Unit) {
    val retry = stringResource(MR.strings.action_retry)
    LaunchedEffect(error, host) {
        if (error != null && host.showSnackbar(error, actionLabel = retry) == SnackbarResult.ActionPerformed) {
            onRetry()
        }
    }
}
