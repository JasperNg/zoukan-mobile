package eu.kanade.presentation.anime.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import eu.kanade.presentation.anime.components.AnimeAction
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
            if (state.query == null) {
                if (onEditCategories != null) {
                    AnimeAction(
                        Icons.Outlined.Category,
                        stringResource(MR.strings.action_edit_categories),
                        "anime.library.categories",
                        onClick = onEditCategories,
                    )
                }
                AnimeAction(
                    Icons.Outlined.Refresh,
                    stringResource(MR.strings.action_update_library),
                    "anime.library.refresh",
                    enabled = !refreshing,
                    onClick = onRefresh,
                )
            } else if (state.query.isNotBlank()) {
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
    BottomAppBar(modifier = Modifier.testTag("anime.library.selection")) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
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
}
