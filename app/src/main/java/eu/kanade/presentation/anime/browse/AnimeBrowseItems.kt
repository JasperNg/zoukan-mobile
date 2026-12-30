package eu.kanade.presentation.anime.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import eu.kanade.presentation.anime.components.AnimeEntry
import eu.kanade.presentation.browse.components.InLibraryBadge
import eu.kanade.presentation.library.components.CommonMangaItemDefaults
import eu.kanade.presentation.util.rememberResourceBitmapPainter
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.anime.data.cache.AnimeCoverCache
import eu.kanade.tachiyomi.anime.ui.browse.AnimePreview
import eu.kanade.tachiyomi.anime.ui.browse.throwIfUnrecoverable
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.library.model.LibraryDisplayMode
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
internal fun AnimeCoverTile(
    anime: Anime,
    source: AnimeCatalogueSource,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    inLibrary: Boolean = anime.favorite,
    isSelected: Boolean = false,
    mode: LibraryDisplayMode = LibraryDisplayMode.CompactGrid,
    titleMaxLines: Int = 2,
) {
    val context = LocalContext.current
    val cover by produceState<ImageRequest?>(
        null,
        context,
        source,
        anime.id,
        anime.thumbnailUrl,
        anime.coverLastModified,
        inLibrary,
    ) {
        // Cover files and extension-provided headers may both require disk access.
        value = withContext(Dispatchers.IO) {
            val url = anime.thumbnailUrl
            val request = ImageRequest.Builder(context)
            try {
                val cache = Injekt.get<AnimeCoverCache>()
                val custom = if (inLibrary) cache.getCustomCoverFile(anime.id).takeIf { it.isFile } else null
                val cached = custom ?: cache.getCoverFile(url)?.takeIf { it.isFile }
                if (cached != null) {
                    return@withContext request.data(cached)
                        .memoryCacheKey("anime-cover:${cached.path}:${anime.coverLastModified}")
                        .build()
                }
                if (source is AnimeHttpSource && url != null) {
                    val headers = NetworkHeaders.Builder()
                    source.headers.forEach { (name, value) -> headers.add(name, value) }
                    request.httpHeaders(headers.build())
                }
            } catch (e: Throwable) {
                // An unavailable cache or a broken extension must not take down the entire grid.
                e.throwIfUnrecoverable()
            }
            request.data(url).build()
        }
    }
    AnimeEntry(
        title = anime.title,
        mode = mode,
        titleMaxLines = titleMaxLines,
        selected = isSelected,
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.testTag("anime_cover_item"),
        badge = { InLibraryBadge(inLibrary) },
    ) { frame ->
        if (cover != null) {
            AsyncImage(
                model = cover,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = frame.alpha(if (inLibrary) CommonMangaItemDefaults.BrowseFavoriteCoverAlpha else 1f),
                error = rememberResourceBitmapPainter(R.drawable.cover_error),
            )
        } else {
            Box(frame.background(MaterialTheme.colorScheme.surfaceContainerHigh))
        }
    }
}

@Composable
internal fun AnimePreviewRow(
    title: String,
    subtitle: String?,
    source: AnimeCatalogueSource?,
    preview: AnimePreview,
    onOpen: () -> Unit,
    onAnime: (Anime) -> Unit,
    onRetry: () -> Unit,
    actions: @Composable () -> Unit = {},
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        ListItem(
            modifier = Modifier.clickable(enabled = source != null, onClick = onOpen),
            content = { Text(title, style = MaterialTheme.typography.titleMedium) },
            supportingContent = subtitle?.let { { Text(it) } },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    actions()
                    if (source != null) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null)
                }
            },
        )
        when {
            source == null -> Text(
                stringResource(MR.strings.source_not_installed, title),
                Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.error,
            )
            preview.error != null -> Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(preview.error, Modifier.weight(1f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = onRetry) { Text(stringResource(MR.strings.action_retry)) }
            }
            preview.entries == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            preview.entries.isEmpty() -> Text(
                stringResource(MR.strings.no_results_found),
                Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
            else -> LazyRow(
                contentPadding = PaddingValues(8.dp),
                horizontalArrangement = Arrangement.spacedBy(CommonMangaItemDefaults.GridHorizontalSpacer),
            ) {
                items(preview.entries, key = { it.id }) { anime ->
                    AnimeCoverTile(
                        anime = anime,
                        source = source,
                        onClick = { onAnime(anime) },
                        modifier = Modifier.width(96.dp),
                        mode = LibraryDisplayMode.ComfortableGrid,
                        titleMaxLines = 3,
                    )
                }
            }
        }
    }
}
