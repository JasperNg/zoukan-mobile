package eu.kanade.tachiyomi.anime.ui.browse

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.extension.interactor.MediaType
import eu.kanade.presentation.anime.browse.AnimeExtensionsContent
import eu.kanade.presentation.anime.browse.AnimeLanguageSheet
import eu.kanade.presentation.anime.components.AnimeLoadError
import eu.kanade.presentation.anime.components.AnimeLoadRetrySnackbar
import eu.kanade.presentation.browse.withMissingExtensions
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.TabContent
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun Screen.AnimeExtensionsTabContent(): TabContent {
    val model = rememberScreenModel { AnimeExtensionsScreenModel() }
    val state by model.state.collectAsState()
    val navigator = LocalNavigator.currentOrThrow
    val openStores = { navigator.push(AnimeExtensionStoresScreen()) }
    var filtering by rememberSaveable { mutableStateOf(false) }

    return TabContent(
        titleRes = AYMR.strings.label_anime_extensions,
        badgeNumber = state.extensions?.updates?.size?.takeIf { it > 0 },
        actions = persistentListOf(
            AppBar.Action(
                title = stringResource(MR.strings.extensionStores),
                icon = Icons.Outlined.Storefront,
                onClick = openStores,
            ),
            AppBar.Action(
                title = stringResource(MR.strings.action_webview_refresh),
                icon = Icons.Outlined.Refresh,
                enabled = !state.refreshing,
                onClick = { model.refresh() },
            ),
            AppBar.OverflowAction(stringResource(MR.strings.action_filter)) { filtering = true },
        ),
    ) { padding, snackbar ->
        LaunchedEffect(model) { model.load() }
        val failure = stringResource(MR.strings.internal_error)
        LaunchedEffect(state.error) {
            state.error?.let {
                snackbar.showSnackbar("$failure\n$it")
                model.clearError()
            }
        }
        val error = state.loadError
        if (error != null && state.extensions == null) {
            AnimeLoadError(error, model::retry, Modifier.padding(padding))
        } else {
            AnimeLoadRetrySnackbar(error, snackbar, model::retry)
            AnimeExtensionsContent(
                state = state,
                contentPadding = padding,
                onStores = openStores,
                onInstall = model::install,
                onUninstall = model::uninstall,
                onTrust = model::trust,
                onCancel = model::cancel,
            )
        }
        if (filtering) {
            AnimeLanguageSheet(
                languages = state.languages,
                enabled = state.enabledLanguages,
                onToggle = model::toggleLanguage,
                onDismiss = { filtering = false },
            )
        }
    }
        // KMK -->
        .withMissingExtensions(MediaType.ANIME)
    // KMK <--
}
