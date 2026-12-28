package eu.kanade.tachiyomi.anime.data.cache

import android.content.Context
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.core.common.util.system.MemoryTier
import java.io.InputStream

class AnimeCoverCache(context: Context) {
    private val cache by lazy {
        AnimeArtworkCache(
            context.cacheDir.resolve("animecovers"),
            context.filesDir.resolve("animecovers/custom"),
            MemoryTier.coilDiskCacheMaxBytes(context) / 4,
        )
    }

    fun getCoverFile(animeThumbnailUrl: String?) = cache.file(animeThumbnailUrl)

    fun getCustomCoverFile(animeId: Long?) = cache.custom(animeId)

    fun setCoverToCache(url: String, inputStream: InputStream) = cache.put(url, inputStream)

    fun setCustomCoverToCache(anime: Anime, inputStream: InputStream) = cache.putCustom(anime.id, inputStream)

    fun deleteFromCache(anime: Anime, deleteCustomCover: Boolean = false) =
        cache.delete(anime.id, anime.thumbnailUrl, deleteCustomCover)

    fun deleteCustomCover(animeId: Long?) = getCustomCoverFile(animeId).delete()

    fun trim() = cache.trim()
}
