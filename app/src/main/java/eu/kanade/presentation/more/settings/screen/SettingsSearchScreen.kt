package eu.kanade.presentation.more.settings.screen

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.paddingFromBaseline
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.UpIcon
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.anime.ui.setting.PlayerSettingsAdvancedScreen
import eu.kanade.tachiyomi.anime.ui.setting.PlayerSettingsAudioScreen
import eu.kanade.tachiyomi.anime.ui.setting.PlayerSettingsDecoderScreen
import eu.kanade.tachiyomi.anime.ui.setting.PlayerSettingsGesturesScreen
import eu.kanade.tachiyomi.anime.ui.setting.PlayerSettingsPlayerScreen
import eu.kanade.tachiyomi.anime.ui.setting.PlayerSettingsSubtitleScreen
import eu.kanade.tachiyomi.anime.ui.setting.SettingsAnimeBrowseScreen
import eu.kanade.tachiyomi.anime.ui.setting.SettingsAnimeLibraryScreen
import eu.kanade.tachiyomi.anime.ui.setting.SettingsPlayerScreen
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.util.runOnEnterKeyPressed
import cafe.adriel.voyager.core.screen.Screen as VoyagerScreen

class SettingsSearchScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val softKeyboardController = LocalSoftwareKeyboardController.current
        val focusManager = LocalFocusManager.current
        val focusRequester = remember { FocusRequester() }
        val listState = rememberLazyListState()

        // Hide keyboard on change screen
        DisposableEffect(Unit) {
            onDispose {
                softKeyboardController?.hide()
            }
        }

        // Hide keyboard on outside text field is touched
        LaunchedEffect(listState.isScrollInProgress) {
            if (listState.isScrollInProgress) {
                focusManager.clearFocus()
            }
        }

        // Request text field focus on launch
        LaunchedEffect(focusRequester) {
            focusRequester.requestFocus()
        }

        val textFieldState = rememberTextFieldState()
        Scaffold(
            topBar = {
                Column {
                    TopAppBar(
                        navigationIcon = {
                            val canPop = remember { navigator.canPop }
                            if (canPop) {
                                IconButton(onClick = navigator::pop) {
                                    UpIcon()
                                }
                            }
                        },
                        title = {
                            BasicTextField(
                                state = textFieldState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester)
                                    .runOnEnterKeyPressed(action = focusManager::clearFocus),
                                textStyle = MaterialTheme.typography.bodyLarge
                                    .copy(color = MaterialTheme.colorScheme.onSurface),
                                lineLimits = TextFieldLineLimits.SingleLine,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                onKeyboardAction = { focusManager.clearFocus() },
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                decorator = {
                                    if (textFieldState.text.isEmpty()) {
                                        Text(
                                            text = stringResource(MR.strings.action_search_settings),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.bodyLarge,
                                        )
                                    }
                                    it()
                                },
                            )
                        },
                        actions = {
                            if (textFieldState.text.isNotEmpty()) {
                                IconButton(onClick = { textFieldState.clearText() }) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = stringResource(MR.strings.action_reset),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        },
                    )
                    HorizontalDivider()
                }
            },
        ) { contentPadding ->
            SearchResult(
                searchKey = textFieldState.text.toString(),
                listState = listState,
                contentPadding = contentPadding,
            ) { result ->
                SearchableSettings.highlightKey = result.highlightKey
                navigator.replace(result.route)
            }
        }
    }
}

@Composable
private fun SearchResult(
    searchKey: String,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(),
    onItemClick: (SearchResultItem) -> Unit,
) {
    if (searchKey.isBlank()) return

    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr

    val index = getIndex()
    val result = searchSettings(index, searchKey.trim(), isLtr)
    LaunchedEffect(searchKey) { listState.scrollToItem(0) }

    Crossfade(
        targetState = result,
        label = "results",
    ) {
        when {
            it.isEmpty() -> {
                EmptyScreen(stringResource(MR.strings.no_results_found))
            }
            else -> {
                LazyColumn(
                    modifier = modifier.fillMaxSize(),
                    state = listState,
                    contentPadding = contentPadding,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    items(it) { item ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onItemClick(item) }
                                .padding(horizontal = 24.dp, vertical = 14.dp),
                        ) {
                            Text(
                                text = item.title,
                                overflow = TextOverflow.Ellipsis,
                                maxLines = 1,
                                fontWeight = FontWeight.Normal,
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = item.breadcrumbs,
                                modifier = Modifier.paddingFromBaseline(top = 16.dp),
                                maxLines = 1,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
@NonRestartableComposable
private fun getIndex() = settingScreens
    // SY -->
    .filter(SearchableSettings::isEnabled)
    // SY <--
    .map { screen ->
        SettingsData(
            title = if (screen in playerSubpages) {
                getLocalizedBreadcrumb(
                    path = stringResource(SettingsPlayerScreen.getTitleRes()),
                    node = stringResource(screen.getTitleRes()),
                    isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr,
                )
            } else {
                stringResource(screen.getTitleRes())
            },
            route = screen,
            contents = screen.getPreferences(),
        )
    }

private fun getLocalizedBreadcrumb(path: String, node: String?, isLtr: Boolean): String {
    return if (node == null) {
        path
    } else {
        if (isLtr) {
            // This locale reads left to right.
            "$path > $node"
        } else {
            // This locale reads right to left.
            "$node < $path"
        }
    }
}

private val playerSubpages = listOf(
    PlayerSettingsPlayerScreen,
    PlayerSettingsGesturesScreen,
    PlayerSettingsDecoderScreen,
    PlayerSettingsSubtitleScreen,
    PlayerSettingsAudioScreen,
    PlayerSettingsAdvancedScreen,
)

internal val settingScreens = listOf(
    SettingsAppearanceScreen,
    SettingsLibraryScreen,
    SettingsAnimeLibraryScreen,
    SettingsReaderScreen,
    SettingsPlayerScreen,
    *playerSubpages.toTypedArray(),
    SettingsDownloadScreen,
    SettingsTrackingScreen,
    // AM (CONNECTIONS) -->
    SettingsConnectionScreen,
    // <-- AM (CONNECTIONS)
    SettingsBrowseScreen,
    SettingsAnimeBrowseScreen,
    SettingsDataScreen,
    SettingsSecurityScreen,
    // SY -->
    SettingsEhScreen,
    SettingsMangadexScreen,
    // SY <--
    SettingsAdvancedScreen,
)

internal data class SettingsData(
    val title: String,
    val route: VoyagerScreen,
    val contents: List<Preference>,
)

internal data class SearchResultItem(
    val route: VoyagerScreen,
    val title: String,
    val breadcrumbs: String,
    val highlightKey: String,
)

internal fun searchSettings(index: List<SettingsData>, query: String, isLtr: Boolean): List<SearchResultItem> {
    val matches = mutableListOf<Pair<Int, SearchResultItem>>()
    for ((path, route, contents) in index) {
        fun match(item: Preference.PreferenceItem<*, *>, group: String? = null) {
            if (!item.enabled || item.title.isBlank() || item is Preference.PreferenceItem.InfoPreference) return
            val breadcrumbs = getLocalizedBreadcrumb(path, group, isLtr)
            val rank = when {
                item.title.equals(query, ignoreCase = true) -> 0
                item.title.contains(query, ignoreCase = true) -> 1
                item.subtitle?.contains(query, ignoreCase = true) == true -> 2
                breadcrumbs.contains(query, ignoreCase = true) -> 3
                else -> return
            }
            matches += rank to SearchResultItem(route, item.title, breadcrumbs, item.title)
        }
        for (pref in contents) {
            when (pref) {
                is Preference.PreferenceGroup -> if (pref.enabled) {
                    pref.preferenceItems.forEach { match(it, pref.title.takeIf(String::isNotBlank)) }
                }
                is Preference.PreferenceItem<*, *> -> match(pref)
            }
        }
    }
    return matches.sortedBy { it.first }.map { it.second }
}
