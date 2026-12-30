package eu.kanade.presentation.anime.components

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults.rememberTooltipPositionProvider
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun FillermarkBadge() {
    Icon(
        imageVector = Icons.AutoMirrored.Filled.Label,
        contentDescription = stringResource(AYMR.strings.filler),
        modifier = Modifier.size(16.dp),
        tint = MaterialTheme.colorScheme.tertiary,
    )
}

@Composable
internal fun FillermarkButton(
    marked: Boolean,
    modifier: Modifier = Modifier,
    iconModifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val description = stringResource(
        if (marked) AYMR.strings.action_remove_fillermark_episode else AYMR.strings.action_fillermark_episode,
    )
    TooltipBox(
        positionProvider = rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(description) } },
        state = rememberTooltipState(),
        focusable = false,
    ) {
        IconButton(onClick = onClick, modifier = modifier) {
            Icon(
                imageVector = if (marked) Icons.AutoMirrored.Filled.Label else Icons.AutoMirrored.Outlined.Label,
                contentDescription = description,
                modifier = iconModifier,
                tint = if (marked) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
