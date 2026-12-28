package eu.kanade.presentation.anime.category

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
    onRename: () -> Unit,
    onHide: () -> Unit,
    onDelete: () -> Unit,
) {
    ElevatedCard(Modifier.testTag("anime_category_item")) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onRename).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.DragHandle, null, Modifier.draggableHandle().padding(12.dp))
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
