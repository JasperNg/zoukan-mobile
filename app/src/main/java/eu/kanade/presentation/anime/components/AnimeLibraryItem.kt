package eu.kanade.presentation.anime.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.library.model.LibraryDisplayMode
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.Badge
import tachiyomi.presentation.core.components.BadgeGroup
import tachiyomi.presentation.core.i18n.stringResource

data class AnimeBadges(
    val unseen: Long = 0,
    val downloaded: Int = 0,
    val language: String = "",
    val source: String = "",
)

@Composable
fun AnimeLibraryGridItem(
    anime: Anime,
    badges: AnimeBadges,
    mode: LibraryDisplayMode,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onResume: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val compact = mode == LibraryDisplayMode.CompactGrid
    val coverOnly = mode == LibraryDisplayMode.CoverOnlyGrid
    Column(
        modifier = modifier.fillMaxWidth().clip(shape)
            .then(if (selected) Modifier.border(3.dp, colors.primary, shape) else Modifier)
            .libraryItem(anime, selected, onClick, onLongClick),
    ) {
        Box(
            modifier = Modifier.fillMaxWidth()
                .aspectRatio(if (mode == LibraryDisplayMode.ComfortableGridPanorama) 3f / 2 else 2f / 3)
                .clip(shape),
        ) {
            AnimeCover(anime, Modifier.fillMaxSize())
            if (compact) {
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(
                            0.25f to Color.Transparent,
                            0.72f to Color.Black.copy(alpha = 0.45f),
                            1f to Color.Black.copy(alpha = 0.88f),
                        ),
                    ),
                )
            }
            AnimeBadgeGroup(badges, Modifier.align(Alignment.TopStart).padding(4.dp))
            if (badges.source.isNotBlank()) {
                Text(
                    text = badges.source,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 4.dp, top = 24.dp, end = 6.dp)
                        .background(Color.Black.copy(alpha = 0.68f), MaterialTheme.shapes.extraSmall)
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
            if (compact) {
                Text(
                    text = anime.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomStart)
                        .padding(start = 8.dp, end = if (onResume != null) 46.dp else 8.dp, bottom = 8.dp),
                )
            }
            if (onResume != null) {
                FilledIconButton(
                    onClick = onResume,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                        .size(36.dp).testTag("anime.library.resume.${anime.id}"),
                ) {
                    Icon(Icons.Filled.PlayArrow, stringResource(MR.strings.action_resume))
                }
            }
            if (selected) {
                Box(Modifier.matchParentSize().background(colors.primary.copy(alpha = 0.36f)))
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = colors.onPrimaryContainer,
                    modifier = Modifier.align(Alignment.Center)
                        .background(colors.primaryContainer, MaterialTheme.shapes.extraLarge).size(36.dp),
                )
            }
        }
        if (!compact && !coverOnly) {
            Text(
                anime.title,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
fun AnimeLibraryListItem(
    anime: Anime,
    badges: AnimeBadges,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onResume: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth()
            .background(if (selected) colors.secondaryContainer else Color.Transparent)
            .libraryItem(anime, selected, onClick, onLongClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AnimeCover(anime, Modifier.width(48.dp).aspectRatio(2f / 3).clip(MaterialTheme.shapes.extraSmall))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = anime.title,
                maxLines = 2,
                style = MaterialTheme.typography.titleSmall,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                AnimeBadgeGroup(badges)
                if (badges.source.isNotBlank()) {
                    Text(
                        badges.source,
                        maxLines = 1,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (selected) {
            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = colors.primary)
        } else if (onResume != null) {
            AnimePlayButton("anime.library.resume.${anime.id}", onResume)
        }
    }
}

private fun Modifier.libraryItem(anime: Anime, checked: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) =
    testTag("anime.library.item.${anime.id}")
        .semantics {
            selected = checked
            contentDescription = anime.title
        }
        .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)

@Composable
private fun AnimeBadgeGroup(badges: AnimeBadges, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val unseen = stringResource(AYMR.strings.action_filter_unseen)
    val downloaded = stringResource(MR.strings.label_downloaded)
    BadgeGroup(modifier) {
        if (badges.downloaded > 0) {
            Badge(
                text = badges.downloaded.toString(),
                modifier = Modifier.semantics { contentDescription = "$downloaded ${badges.downloaded}" },
                color = colors.tertiary,
                textColor = colors.onTertiary,
            )
        }
        if (badges.unseen > 0) {
            Badge(
                text = badges.unseen.toString(),
                modifier = Modifier.semantics { contentDescription = "$unseen ${badges.unseen}" },
                color = colors.primary,
                textColor = colors.onPrimary,
            )
        }
        if (badges.language.isNotBlank()) {
            Badge(text = badges.language.uppercase(), color = colors.surface, textColor = colors.onSurface)
        }
    }
}
