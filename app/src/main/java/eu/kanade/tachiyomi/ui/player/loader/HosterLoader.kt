package eu.kanade.tachiyomi.ui.player.loader

import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.HosterState
import kotlinx.coroutines.CancellationException
import tachiyomi.core.common.util.lang.withIOContext

object HosterLoader {
    /** Keep source order, preferring a marked video and skipping pending or failed links. */
    fun selectBestVideo(states: List<HosterState>): Pair<Int, Int> {
        var fallback: Pair<Int, Int>? = null
        states.forEachIndexed { hostIndex, host ->
            if (host !is HosterState.Ready) return@forEachIndexed
            for ((videoIndex, video) in host.videoList.withIndex()) {
                val state = host.videoState.getOrNull(videoIndex)
                if (state != Video.State.Queue && state != Video.State.Ready) continue
                if (video.preferred) return hostIndex to videoIndex
                if (fallback == null && video.videoUrl.isNotBlank()) fallback = hostIndex to videoIndex
            }
        }
        return fallback ?: (-1 to -1)
    }

    suspend fun getBestVideo(source: AnimeSource, hosterList: List<Hoster>): Video? {
        // Only ask lazy hosters for streams after all ordinary links have failed.
        val (lazy, eager) = hosterList.partition { it.lazy }
        val fallback = mutableListOf<Video>()
        for (hoster in eager) {
            val state = EpisodeLoader.loadHosterVideos(source, hoster) as? HosterState.Ready ?: continue
            for (video in state.videoList) {
                if (video.preferred) {
                    getResolvedVideo(source, video)?.let { return it }
                } else {
                    fallback += video
                }
            }
        }
        fallback.firstNotNullOfOrNull { getResolvedVideo(source, it) }?.let { return it }
        for (hoster in lazy) {
            val state = EpisodeLoader.loadHosterVideos(source, hoster, force = true) as? HosterState.Ready ?: continue
            state.videoList.sortedByDescending { it.preferred }
                .firstNotNullOfOrNull { getResolvedVideo(source, it) }?.let { return it }
        }
        return null
    }

    suspend fun getResolvedVideo(source: AnimeSource?, video: Video): Video? = withIOContext {
        val resolved = if (source is AnimeHttpSource && !video.initialized) {
            try {
                source.resolveVideo(video)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        } else {
            video
        }
        resolved?.takeIf { it.videoUrl.isNotBlank() && it.videoUrl != "null" }?.copy(initialized = true)
    }
}
