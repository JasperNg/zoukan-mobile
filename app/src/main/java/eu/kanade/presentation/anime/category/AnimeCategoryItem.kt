package eu.kanade.presentation.anime.category

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import sh.calvin.reorderable.ReorderableCollectionItemScope
import tachiyomi.anime.domain.category.model.Category
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun ReorderableCollectionItemScope.AnimeCategoryItem(
    category: Category,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMove: (Int) -> Unit,
    onRename: () -> Unit,
    onHide: () -> Unit,
    onDelete: () -> Unit,
) {
    ElevatedCard(Modifier.testTag("anime_category_item")) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onRename).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                var menu by remember { mutableStateOf(false) }
                IconButton(
                    modifier = Modifier.draggableHandle(),
                    enabled = canMoveUp || canMoveDown,
                    onClick = { menu = true },
                ) {
                    Icon(Icons.Outlined.DragHandle, stringResource(MR.strings.action_menu_overflow_description))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(KMR.strings.action_move_up)) },
                        leadingIcon = { Icon(Icons.Outlined.ArrowUpward, null) },
                        enabled = canMoveUp,
                        onClick = {
                            menu = false
                            onMove(-1)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(KMR.strings.action_move_down)) },
                        leadingIcon = { Icon(Icons.Outlined.ArrowDownward, null) },
                        enabled = canMoveDown,
                        onClick = {
                            menu = false
                            onMove(1)
                        },
                    )
                }
            }
            Text(
                text = category.name,
                modifier = Modifier.weight(1f),
                color = LocalContentColor.current.let { if (category.hidden) it.copy(alpha = 0.6f) else it },
                textDecoration = TextDecoration.LineThrough.takeIf { category.hidden },
            )
            IconButton(onClick = onRename) {
                Icon(Icons.Outlined.Edit, stringResource(MR.strings.action_rename_category))
            }
            IconButton(onClick = onHide, modifier = Modifier.testTag("anime_category_toggle_hidden")) {
                Icon(
                    if (category.hidden) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                    stringResource(
                        if (category.hidden) KMR.strings.action_show_hidden_categories else KMR.strings.action_hide,
                    ),
                )
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.Delete, stringResource(MR.strings.action_delete))
            }
        }
    }
}
