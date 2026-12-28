package eu.kanade.tachiyomi.anime.data.cache

import android.content.Context
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.core.common.util.system.MemoryTier
import java.io.InputStream

class AnimeBackgroundCache(context: Context) {
    private val cache by lazy {
        AnimeArtworkCache(
            context.cacheDir.resolve("animebackgrounds"),
            context.filesDir.resolve("animebackgrounds/custom"),
            MemoryTier.coilDiskCacheMaxBytes(context) / 4,
        )
    }

    fun getBackgroundFile(animeBackgroundUrl: String?) = cache.file(animeBackgroundUrl)

    fun getCustomBackgroundFile(animeId: Long?) = cache.custom(animeId)

    fun setBackgroundToCache(url: String, inputStream: InputStream) = cache.put(url, inputStream)

    fun setCustomBackgroundToCache(anime: Anime, inputStream: InputStream) = cache.putCustom(anime.id, inputStream)

    fun deleteFromCache(anime: Anime, deleteCustomBackground: Boolean = false) =
        cache.delete(anime.id, anime.backgroundUrl, deleteCustomBackground)

    fun deleteCustomBackground(animeId: Long?) = getCustomBackgroundFile(animeId).delete()

    fun trim() = cache.trim()
}
