package eu.kanade.presentation.anime.library

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import eu.kanade.presentation.anime.components.AnimeAction
import eu.kanade.presentation.anime.components.AnimeBottomActions
import eu.kanade.presentation.anime.components.AnimeSearchBar
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarTitle
import eu.kanade.tachiyomi.anime.ui.library.AnimeLibraryScreenModel
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun AnimeLibraryToolbar(
    state: AnimeLibraryScreenModel.State,
    refreshing: Boolean,
    onClear: () -> Unit,
    onSelectAll: () -> Unit,
    onSearch: (String?) -> Unit,
    onGlobalSearch: (String) -> Unit,
    onEditCategories: (() -> Unit)?,
    onSettings: () -> Unit,
    onRefresh: () -> Unit,
) {
    if (state.selection.isNotEmpty()) {
        AppBar(
            titleContent = { AppBarTitle(state.selection.size.toString()) },
            isActionMode = true,
            onCancelActionMode = onClear,
            actions = {
                AnimeAction(Icons.Outlined.SelectAll, stringResource(MR.strings.action_select_all), "anime.library.selectAll") {
                    onSelectAll()
                }
            },
        )
    } else {
        AnimeSearchBar(
            title = stringResource(AYMR.strings.label_anime_library),
            tag = "anime.library",
            query = state.query,
            onQueryChange = onSearch,
            onSearch = onGlobalSearch,
        ) {
            if (!state.query.isNullOrBlank()) {
                AnimeAction(Icons.Outlined.Public, stringResource(MR.strings.action_global_search), "anime.library.globalSearch") {
                    onGlobalSearch(state.query)
                }
            }
            AnimeAction(
                Icons.Outlined.FilterList,
                stringResource(MR.strings.action_filter),
                "anime.library.settings.open",
                tint = if (state.options.filtered) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                onClick = onSettings,
            )
            if (state.query == null) {
                var menu by remember { mutableStateOf(false) }
                Box {
                    AnimeAction(
                        Icons.Outlined.MoreVert,
                        stringResource(MR.strings.action_menu_overflow_description),
                        "anime.library.more",
                    ) { menu = true }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(MR.strings.action_update_library)) },
                            leadingIcon = { Icon(Icons.Outlined.Refresh, stringResource(MR.strings.action_update_library)) },
                            modifier = Modifier.testTag("anime.library.refresh"),
                            enabled = !refreshing,
                            onClick = {
                                menu = false
                                onRefresh()
                            },
                        )
                        if (onEditCategories != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(MR.strings.action_edit_categories)) },
                                leadingIcon = { Icon(Icons.Outlined.Category, stringResource(MR.strings.action_edit_categories)) },
                                modifier = Modifier.testTag("anime.library.categories"),
                                onClick = {
                                    menu = false
                                    onEditCategories()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AnimeSelectionBar(
    onCategory: () -> Unit,
    onMarkSeen: (Boolean) -> Unit,
    onDownload: () -> Unit,
    onRemove: () -> Unit,
) {
    AnimeBottomActions(Modifier.testTag("anime.library.selection")) {
        AnimeAction(
            Icons.Outlined.Category,
            stringResource(MR.strings.action_move_category),
            "anime.library.selection.categories",
            onClick = onCategory,
        )
        AnimeAction(
            Icons.Outlined.Visibility,
            stringResource(AYMR.strings.action_mark_as_seen),
            "anime.library.selection.seen",
        ) { onMarkSeen(true) }
        AnimeAction(
            Icons.Outlined.VisibilityOff,
            stringResource(AYMR.strings.action_mark_as_unseen),
            "anime.library.selection.unseen",
        ) { onMarkSeen(false) }
        AnimeAction(
            Icons.Outlined.Download,
            stringResource(AYMR.strings.action_download_unseen),
            "anime.library.selection.download",
            onClick = onDownload,
        )
        AnimeAction(
            Icons.Outlined.DeleteOutline,
            stringResource(MR.strings.remove_from_library),
            "anime.library.selection.remove",
            onClick = onRemove,
        )
    }
}
