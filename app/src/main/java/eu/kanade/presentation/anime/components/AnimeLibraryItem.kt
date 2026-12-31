package eu.kanade.presentation.anime.components

import android.util.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import eu.kanade.presentation.library.components.GRID_SELECTED_COVER_ALPHA
import eu.kanade.presentation.library.components.LanguageBadge
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.library.model.LibraryDisplayMode
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.Badge
import tachiyomi.presentation.core.components.BadgeGroup
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.selectedBackground
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

data class AnimeBadges(
    val unseen: Long = 0,
    val downloaded: Int = 0,
    val language: String = "",
    val source: String = "",
)

/** Manga's cover composables resolve manga cache keys. Keep the anime loader in this shared frame. */
@Composable
internal fun AnimeEntry(
    title: String,
    mode: LibraryDisplayMode,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    titleMaxLines: Int = 2,
    resume: (@Composable (Boolean) -> Unit)? = null,
    badge: @Composable () -> Unit = {},
    cover: @Composable (Modifier) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val base = modifier.fillMaxWidth().semantics {
        this.selected = selected
        if (mode == LibraryDisplayMode.CoverOnlyGrid) text = AnnotatedString(title)
    }
    if (mode == LibraryDisplayMode.List) {
        Row(
            modifier = base.selectedBackground(selected).height(56.dp)
                .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            cover(Modifier.size(40.dp).clip(MaterialTheme.shapes.extraSmall))
            Text(
                title,
                Modifier.padding(horizontal = 16.dp).weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            badge()
            if (resume != null) Box(Modifier.padding(start = 8.dp)) { resume(true) }
        }
        return
    }
    val compact = mode == LibraryDisplayMode.CompactGrid
    Column(
        modifier = base.clip(MaterialTheme.shapes.small)
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .background(if (selected) colors.secondary else Color.Transparent)
            .padding(4.dp),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxWidth()
                .aspectRatio(if (mode == LibraryDisplayMode.ComfortableGridPanorama) 3f / 2 else 2f / 3)
                .clip(MaterialTheme.shapes.extraSmall),
        ) {
            // Compact titles share the row with a 28 dp button, 6 dp margin and 16 dp title padding.
            val minResumeWidth = if (compact) 50.dp + 56.dp * LocalDensity.current.fontScale else 44.dp
            val showResume = maxWidth >= minResumeWidth
            cover(Modifier.fillMaxSize().alpha(if (selected) GRID_SELECTED_COVER_ALPHA else 1f))
            if (compact) {
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.33f)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xAA000000)))),
                )
                Row(Modifier.align(Alignment.BottomStart), verticalAlignment = Alignment.Bottom) {
                    Text(
                        title,
                        modifier = Modifier.weight(1f).padding(8.dp),
                        style = MaterialTheme.typography.titleSmall.copy(
                            color = Color.White,
                            shadow = Shadow(color = Color.Black, blurRadius = 4f),
                        ),
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (showResume && resume != null) Box(Modifier.padding(end = 6.dp, bottom = 6.dp)) { resume(true) }
                }
            } else if (showResume && resume != null) {
                Box(Modifier.align(Alignment.BottomEnd).padding(6.dp)) { resume(false) }
            }
            Box(Modifier.align(Alignment.TopStart).padding(4.dp)) { badge() }
        }
        if (!compact && mode != LibraryDisplayMode.CoverOnlyGrid) {
            Text(
                title,
                modifier = Modifier.padding(4.dp),
                minLines = 2,
                maxLines = titleMaxLines,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                style = MaterialTheme.typography.titleSmall,
                color = if (selected) colors.onSecondary else LocalContentColor.current,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun AnimeLibraryEntry(
    anime: Anime,
    badges: AnimeBadges,
    mode: LibraryDisplayMode,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onResume: (() -> Unit)?,
) {
    AnimeEntry(
        title = anime.title,
        mode = mode,
        selected = selected,
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = Modifier.testTag("anime.library.item.${anime.id}").semantics { contentDescription = anime.title },
        badge = { AnimeBadgeGroup(anime.source, badges) },
        resume = onResume?.let { play ->
            { small ->
                FilledIconButton(
                    modifier = Modifier.size(if (small) 28.dp else 32.dp).testTag("anime.library.resume.${anime.id}"),
                    shape = MaterialTheme.shapes.small,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f),
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                    onClick = play,
                ) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        stringResource(if (mode == LibraryDisplayMode.List) AYMR.strings.action_play else MR.strings.action_resume),
                        Modifier.size(if (small) 16.dp else 20.dp),
                    )
                }
            }
        },
    ) { AnimeCover(anime, it) }
}

private val iconConversionLock = Any()
private val sourceIcons = LruCache<Long, ImageBitmap>(48)

@Composable
private fun sourceIcon(sourceId: Long): ImageBitmap? = key(sourceId) {
    produceState<ImageBitmap?>(sourceIcons.get(sourceId)) {
        if (value != null) return@produceState
        value = withContext(Dispatchers.Default) {
            val extensions = Injekt.get<AnimeExtensionManager>()
            extensions.isInitialized.first { it }
            // Shared drawables mutate their bounds during conversion.
            synchronized(iconConversionLock) {
                sourceIcons.get(sourceId) ?: extensions.getAppIconForSource(sourceId)
                    ?.toBitmap(48, 48)?.asImageBitmap()?.also { sourceIcons.put(sourceId, it) }
            }
        }
    }.value
}

@Composable
private fun AnimeBadgeGroup(sourceId: Long, badges: AnimeBadges) {
    val colors = MaterialTheme.colorScheme
    val unseen = stringResource(AYMR.strings.action_filter_unseen)
    val downloaded = stringResource(MR.strings.label_downloaded)
    BadgeGroup {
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
        val local = sourceId == LocalAnimeSource.ID
        LanguageBadge(local, badges.language)
        if (badges.source.isNotBlank()) {
            val icon = sourceIcon(sourceId)
            val modifier = Modifier.semantics { contentDescription = badges.source }
            if (icon != null) {
                Badge(imageBitmap = icon, modifier = modifier.scale(1.3f).height(18.dp))
            } else {
                Badge(
                    imageVector = if (local) Icons.Outlined.Folder else Icons.Outlined.VideoLibrary,
                    modifier = modifier,
                    color = colors.tertiary,
                    iconColor = colors.onTertiary,
                )
            }
        }
    }
}
