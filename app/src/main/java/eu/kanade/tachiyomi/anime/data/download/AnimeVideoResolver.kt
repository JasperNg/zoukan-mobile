package eu.kanade.tachiyomi.anime.data.download

import eu.kanade.domain.anime.model.toSEpisode
import eu.kanade.tachiyomi.anime.data.download.model.AnimeDownload
import eu.kanade.tachiyomi.animesource.model.Hoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.animesource.online.ParsedAnimeHttpSource
import kotlinx.coroutines.CancellationException
import java.io.IOException

/** Support both the legacy video-list API and extensions that lazily resolve a list of hosters. */
internal suspend fun AnimeDownload.resolveVideo(): Video {
    val chosen = video
    if (chosen != null) return source.resolve(chosen) ?: throw IOException("Could not resolve selected video")

    val episode = episode.toSEpisode()
    val hosters = with(source) {
        if (hasHosters()) getHosterList(episode).sortHosters() else getVideoList(episode).sortVideos().toHosterList()
    }
    var failure: Throwable? = null
    for (hoster in hosters) {
        try {
            val videos = hoster.videoList ?: with(source) { getVideoList(hoster).sortVideos() }
            for (candidate in videos.sortedByDescending { it.preferred }) {
                try {
                    source.resolve(candidate)?.let { return it }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = e
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e
        }
    }
    throw IOException("No playable anime video", failure)
}

private fun AnimeHttpSource.hasHosters(): Boolean {
    var current: Class<*> = javaClass
    while (current != AnimeHttpSource::class.java && current != ParsedAnimeHttpSource::class.java) {
        if (current.declaredMethods.any { it.name in HOSTER_METHODS }) return true
        current = current.superclass ?: return false
    }
    return false
}

private val HOSTER_METHODS = setOf("getHosterList", "hosterListRequest", "hosterListParse")

@Suppress("DEPRECATION")
private suspend fun AnimeHttpSource.resolve(video: Video): Video? {
    val result = if (video.initialized) video else resolveVideo(video) ?: return null
    val url = if (result.videoUrl.isBlank() || result.videoUrl == "null") getVideoUrl(result) else result.videoUrl
    return result.copy(videoUrl = url, initialized = true).takeIf { url.isNotBlank() && url != "null" }
}
