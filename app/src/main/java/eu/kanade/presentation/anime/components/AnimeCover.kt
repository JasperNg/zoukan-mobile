package eu.kanade.presentation.anime.components

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.core.net.toUri
import coil3.Image
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.request.allowHardware
import coil3.request.allowRgb565
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.anime.data.cache.AnimeBackgroundCache
import eu.kanade.tachiyomi.anime.data.cache.AnimeCoverCache
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import okio.buffer
import okio.source
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.manga.model.MangaCover
import tachiyomi.core.common.util.system.MemoryTier
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.IOException

@Composable
fun AnimeCover(
    anime: Anime,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    onLoaded: ((Image) -> Unit)? = null,
) {
    ArtworkImage(
        artwork = Artwork(
            anime.id,
            anime.source,
            anime.thumbnailUrl,
            anime.coverLastModified,
            customUrl = anime.thumbnailUrl != anime.ogThumbnailUrl,
        ),
        modifier = modifier,
        contentDescription = contentDescription,
        onLoaded = onLoaded,
    )
}

@Composable
fun AnimeCover(
    cover: MangaCover,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    onLoaded: ((Image) -> Unit)? = null,
) {
    ArtworkImage(
        artwork = Artwork(cover.mangaId, cover.sourceId, cover.url, cover.lastModified, customUrl = cover.url != cover.ogUrl),
        modifier = modifier,
        contentDescription = contentDescription,
        onLoaded = onLoaded,
    )
}

@Composable
internal fun AnimeBackdrop(anime: Anime, modifier: Modifier = Modifier) {
    if (anime.backgroundUrl.isNullOrBlank() && anime.backgroundLastModified == 0L) {
        AnimeCover(anime, modifier)
    } else {
        ArtworkImage(
            Artwork(anime.id, anime.source, anime.backgroundUrl, anime.backgroundLastModified, background = true),
            modifier,
        )
    }
}

@Composable
internal fun AnimeThumbnail(url: String?, sourceId: Long, modifier: Modifier = Modifier) {
    ArtworkImage(Artwork(null, sourceId, url, 0L), modifier)
}

@Composable
private fun ArtworkImage(
    artwork: Artwork,
    modifier: Modifier,
    contentDescription: String? = null,
    onLoaded: ((Image) -> Unit)? = null,
) {
    val context = LocalContext.current
    val software = onLoaded != null
    val request = remember(context, artwork, software) {
        ImageRequest.Builder(context)
            .data(artwork)
            .memoryCacheKey("anime:$artwork")
            .fetcherFactory(ArtworkFetcher)
            .allowHardware(!software)
            .allowRgb565(MemoryTier.from(context) == MemoryTier.LOW)
            .build()
    }

    // Keep Coil's shared, memory-tier-bounded loader and its layout-aware size resolver.
    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentScale = ContentScale.Crop,
        error = painterResource(R.drawable.cover_error_vector),
        onSuccess = { onLoaded?.invoke(it.result.image) },
    )
}

private data class Artwork(
    val animeId: Long?,
    val sourceId: Long,
    val url: String?,
    val lastModified: Long,
    val background: Boolean = false,
    val customUrl: Boolean = false,
)

/** A per-request factory keeps the manga and anime caches separate, even for identical numeric IDs. */
private object ArtworkFetcher : Fetcher.Factory<Artwork> {
    override fun create(data: Artwork, options: Options, imageLoader: ImageLoader) = Fetcher {
        withContext(Dispatchers.IO) { load(options.context, data, options.networkCachePolicy.readEnabled) }
    }

    private suspend fun load(context: Context, data: Artwork, allowNetwork: Boolean): SourceFetchResult {
        val covers = Injekt.get<AnimeCoverCache>()
        val backgrounds = Injekt.get<AnimeBackgroundCache>()
        data.animeId?.let { id ->
            val custom = if (data.background) backgrounds.getCustomBackgroundFile(id) else covers.getCustomCoverFile(id)
            if (custom.isFile) return fromFile(custom)
        }
        val path = data.url?.takeIf { it.isNotBlank() } ?: throw IOException("No artwork")
        val local = data.sourceId == LocalAnimeSource.ID
        if (local && (path.startsWith('/') || path.startsWith("file:"))) {
            return fromFile(File(if (path.startsWith('/')) path else requireNotNull(path.toUri().path)))
        }
        if (local && path.startsWith("content:")) {
            val stream = context.contentResolver.openInputStream(path.toUri()) ?: throw IOException("Artwork unavailable")
            return SourceFetchResult(
                source = ImageSource(stream.source().buffer(), FileSystem.SYSTEM),
                mimeType = null,
                dataSource = DataSource.DISK,
            )
        }
        // A user-supplied cover must never receive an extension's request headers or credentials.
        val sources = if (data.customUrl || local) null else Injekt.get<AnimeSourceManager>()
        val initializing = sources != null && !sources.isInitialized.value
        val source = sources?.get(data.sourceId) as? AnimeHttpSource
        suspend fun fetch(provider: AnimeHttpSource?) = loadRemote(data, path, allowNetwork, provider, covers, backgrounds)
        return try {
            fetch(source)
        } catch (error: Exception) {
            if (!initializing || source != null || !allowNetwork || (error !is IOException && error !is HttpException)) throw error
            // Retry exactly once, only if a missing extension can now supply a base URL or headers.
            checkNotNull(sources).isInitialized.first { it }
            val installed = sources.get(data.sourceId) as? AnimeHttpSource ?: throw error
            fetch(installed)
        }
    }

    private suspend fun loadRemote(
        data: Artwork,
        path: String,
        allowNetwork: Boolean,
        source: AnimeHttpSource?,
        covers: AnimeCoverCache,
        backgrounds: AnimeBackgroundCache,
    ): SourceFetchResult {
        val url = if (path.toHttpUrlOrNull() != null) {
            path
        } else {
            source?.baseUrl?.toHttpUrlOrNull()?.resolve(path)?.toString() ?: throw IOException("Invalid artwork URL")
        }
        val file = requireNotNull(if (data.background) backgrounds.getBackgroundFile(url) else covers.getCoverFile(url))
        if (file.isFile) return fromFile(file)
        if (!allowNetwork) throw IOException("Artwork is not cached")

        val client = source?.client ?: Injekt.get<NetworkHelper>().client
        val request = Request.Builder()
            .url(url)
            .apply { source?.headers?.let { headers(it) } }
            .cacheControl(CacheControl.Builder().noStore().build())
            .build()
        client.newCall(request).awaitSuccess().use {
            val stream = it.body.byteStream()
            if (data.background) backgrounds.setBackgroundToCache(url, stream) else covers.setCoverToCache(url, stream)
        }
        return fromFile(file, DataSource.NETWORK)
    }

    private fun fromFile(file: File, origin: DataSource = DataSource.DISK) = SourceFetchResult(
        source = ImageSource(file = file.toOkioPath(), fileSystem = FileSystem.SYSTEM),
        mimeType = null,
        dataSource = origin,
    )
}
