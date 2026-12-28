package eu.kanade.presentation.anime.setting

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.ArrowDropUp
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import tachiyomi.anime.domain.custombuttons.model.CustomButton
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun CustomButtonListItem(
    customButton: CustomButton,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    isFavorite: Boolean,
    onMoveUp: (CustomButton) -> Unit,
    onMoveDown: (CustomButton) -> Unit,
    onTogglePrimary: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ElevatedCard(
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onEdit() }
                .padding(
                    start = MaterialTheme.padding.medium,
                    top = MaterialTheme.padding.medium,
                    end = MaterialTheme.padding.medium,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(imageVector = Icons.Outlined.Code, contentDescription = null)
            Text(
                text = customButton.name,
                modifier = Modifier
                    .padding(start = MaterialTheme.padding.medium),
            )
        }
        Text(
            text = customButton.content,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(
                    top = MaterialTheme.padding.small,
                    start = MaterialTheme.padding.medium,
                ),
        )
        Row {
            IconButton(
                onClick = { onMoveUp(customButton) },
                enabled = canMoveUp,
            ) {
                Icon(
                    imageVector = Icons.Outlined.ArrowDropUp,
                    contentDescription = stringResource(KMR.strings.action_move_up),
                )
            }
            IconButton(
                onClick = { onMoveDown(customButton) },
                enabled = canMoveDown,
            ) {
                Icon(
                    imageVector = Icons.Outlined.ArrowDropDown,
                    contentDescription = stringResource(KMR.strings.action_move_down),
                )
            }
            Spacer(modifier = Modifier.weight(1f))

            val starColor = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            val starImage = if (isFavorite) Icons.Outlined.Star else Icons.Outlined.StarOutline
            IconToggleButton(checked = isFavorite, onCheckedChange = { onTogglePrimary() }) {
                Icon(
                    imageVector = starImage,
                    tint = starColor,
                    contentDescription = stringResource(AYMR.strings.player_sheets_sub_delay_subtitle_type_primary),
                )
            }
            IconButton(onClick = onEdit) {
                Icon(
                    imageVector = Icons.Outlined.Edit,
                    contentDescription = stringResource(MR.strings.action_edit),
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = stringResource(MR.strings.action_delete),
                )
            }
        }
    }
}
