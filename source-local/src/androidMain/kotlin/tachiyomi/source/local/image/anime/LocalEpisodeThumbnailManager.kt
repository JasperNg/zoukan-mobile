package tachiyomi.source.local.image.anime

import android.content.Context
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import tachiyomi.source.local.io.anime.LocalAnimeSourceFileSystem
import java.io.InputStream

actual class LocalEpisodeThumbnailManager(context: Context, fileSystem: LocalAnimeSourceFileSystem) {
    private val images = LocalAnimeImageStore(context, fileSystem)

    actual fun find(animeUrl: String, fileName: String): UniFile? =
        images.find(animeUrl, fileName.removeSuffix(".jpg"))

    actual fun update(anime: SAnime, episode: SEpisode, inputStream: InputStream): UniFile? =
        images.update(anime.url, episode.thumbnailStem, inputStream)?.also { episode.preview_url = it.uri.toString() }
}

// A name in episodes.json can change or contain path separators. Use the video's file name.
internal val SEpisode.thumbnailStem: String
    get() = url.substringAfterLast('/').substringBeforeLast('.') + "-thumbnail"
