package tachiyomi.source.local.image.anime

import android.content.Context
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.animesource.model.SAnime
import tachiyomi.source.local.io.anime.LocalAnimeSourceFileSystem
import java.io.InputStream

actual class LocalAnimeBackgroundManager(context: Context, fileSystem: LocalAnimeSourceFileSystem) {
    private val images = LocalAnimeImageStore(context, fileSystem)

    actual fun find(animeUrl: String): UniFile? = images.find(animeUrl, "background")

    actual fun update(anime: SAnime, inputStream: InputStream): UniFile? =
        images.update(anime.url, "background", inputStream)?.also { anime.background_url = it.uri.toString() }
}
