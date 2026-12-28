package eu.kanade.presentation.anime.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil3.Image
import eu.kanade.presentation.anime.components.AnimeBackdrop
import eu.kanade.presentation.anime.components.AnimeCover
import eu.kanade.presentation.manga.components.ExpandableMangaDescription
import eu.kanade.tachiyomi.anime.ui.detail.AnimeDetails
import eu.kanade.tachiyomi.util.system.copyToClipboard
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun AnimeDetailHeader(
    details: AnimeDetails,
    trackingCount: Int,
    expanded: Boolean,
    onCover: ((Image) -> Unit)?,
    onAction: (DetailAction) -> Unit,
    onOpen: (Long) -> Unit,
    onSearch: (String) -> Unit,
) {
    val anime = details.anime
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var preview by rememberSaveable { mutableStateOf(false) }
    Column {
        Box {
            Box(Modifier.fillMaxWidth().height(232.dp)) {
                AnimeBackdrop(anime, Modifier.matchParentSize())
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(
                            0f to colors.surface.copy(alpha = 0.2f),
                            0.45f to colors.surface.copy(alpha = 0.85f),
                            1f to colors.surface,
                        ),
                    ),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 88.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AnimeCover(
                    anime = anime,
                    modifier = Modifier.width(108.dp).aspectRatio(2f / 3).clip(MaterialTheme.shapes.medium)
                        .testTag("anime.detail.cover").clickable { preview = true },
                    contentDescription = anime.title,
                    onLoaded = onCover,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        anime.title,
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.testTag("anime.detail.title").clickable { onSearch(anime.title) },
                    )
                    listOfNotNull(anime.author, anime.artist).filter { it.isNotBlank() }.distinct().forEach { name ->
                        Text(
                            name,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.clickable { onSearch(name) },
                        )
                    }
                    Text(
                        "${animeStatus(anime.status)} · ${details.sourceName}",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurfaceVariant,
                    )
                    anime.parentId?.let { parent ->
                        TextButton(
                            onClick = { onOpen(parent) },
                            modifier = Modifier.testTag("anime.detail.seasons"),
                        ) { Text(stringResource(AYMR.strings.label_show_seasons)) }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
            ActionButton(
                title = stringResource(if (anime.favorite) MR.strings.in_library else MR.strings.add_to_library),
                icon = if (anime.favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                active = anime.favorite,
                tag = "anime.detail.favorite",
                onClick = { onAction(DetailAction.Favorite) },
                onLongClick = { onAction(DetailAction.Categories) },
            )
            ActionButton(
                title = if (trackingCount == 0) {
                    stringResource(MR.strings.manga_tracking_tab)
                } else {
                    pluralStringResource(MR.plurals.num_trackers, count = trackingCount, trackingCount)
                },
                icon = if (trackingCount > 0) Icons.Outlined.Done else Icons.Outlined.Sync,
                active = trackingCount > 0,
                tag = "anime.detail.tracking",
                onClick = { onAction(DetailAction.Tracking) },
            )
            details.webUrl?.let { url ->
                ActionButton(
                    title = stringResource(MR.strings.action_web_view),
                    icon = Icons.Outlined.Language,
                    active = false,
                    tag = "anime.detail.web",
                    onClick = { onAction(DetailAction.Web) },
                    onLongClick = { context.copyToClipboard(url, url) },
                )
            }
        }
        ExpandableMangaDescription(
            defaultExpandState = expanded,
            description = anime.description,
            tagsProvider = { anime.genre },
            notes = anime.notes,
            onTagSearch = onSearch,
            onCopyTagToClipboard = { context.copyToClipboard(it, it) },
            onEditNotes = { onAction(DetailAction.Notes) },
            searchMetadataChips = null,
            doSearch = { query, _ -> onSearch(query) },
            modifier = Modifier.testTag("anime.detail.description"),
        )
    }
    if (preview) {
        Dialog(onDismissRequest = { preview = false }) {
            AnimeCover(
                anime,
                Modifier.fillMaxWidth().aspectRatio(2f / 3).clip(MaterialTheme.shapes.medium).clickable { preview = false },
                anime.title,
            )
        }
    }
}

@Composable
private fun RowScope.ActionButton(
    title: String,
    icon: ImageVector,
    active: Boolean,
    tag: String,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    TextButton(onClick = onClick, onLongClick = onLongClick, modifier = Modifier.weight(1f).testTag(tag)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
            Text(title, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, color = tint)
        }
    }
}
