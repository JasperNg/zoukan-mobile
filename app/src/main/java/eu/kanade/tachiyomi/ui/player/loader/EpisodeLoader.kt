package eu.kanade.tachiyomi.ui.player.loader

import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Hoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.animesource.online.ParsedAnimeHttpSource
import eu.kanade.tachiyomi.ui.player.PlayerDownloadBridge
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.HosterState
import kotlinx.coroutines.CancellationException
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.core.common.util.lang.withIOContext

/** Resolve downloaded files first. LocalAnimeSource also implements the normal hoster API. */
object EpisodeLoader {
    suspend fun getHosters(
        episode: Episode,
        anime: Anime,
        source: AnimeSource,
        downloads: PlayerDownloadBridge = PlayerDownloadBridge.get(),
        downloadedOnly: Boolean = false,
    ): List<Hoster> = withIOContext {
        downloads.buildLocalVideo(source, anime, episode)?.let {
            return@withIOContext listOf(it.copy(initialized = true)).toHosterList()
        }
        if (downloadedOnly) return@withIOContext emptyList()
        streamHosters(episode, source)
    }

    internal suspend fun streamHosters(episode: Episode, source: AnimeSource): List<Hoster> = withIOContext {
        val item = episode.toSourceEpisode()
        if (source is AnimeHttpSource) {
            if (checkHasHosters(source)) {
                source.run { getHosterList(item).sortHosters() }
            } else {
                source.getVideoList(item).toHosterList()
            }
        } else {
            try {
                source.getHosterList(item)
            } catch (error: IllegalStateException) {
                if (error.message != "Not used") throw error
                source.getVideoList(item).toHosterList()
            }
        }
    }

    // Older HTTP extensions only implement getVideoList(SEpisode).
    private fun checkHasHosters(source: AnimeHttpSource): Boolean {
        var current: Class<*> = source.javaClass
        while (current != ParsedAnimeHttpSource::class.java && current != AnimeHttpSource::class.java) {
            if (current.declaredMethods.any { it.name in hosterMethods }) return true
            current = current.superclass ?: return false
        }
        return false
    }

    private val hosterMethods = setOf("getHosterList", "hosterListRequest", "hosterListParse")

    suspend fun loadHosterVideos(source: AnimeSource, hoster: Hoster, force: Boolean = false): HosterState {
        if (!force && hoster.lazy) return HosterState.Idle(hoster.hosterName)
        return try {
            val videos = withIOContext {
                val entries = hoster.videoList ?: source.getVideoList(hoster)
                if (source is AnimeHttpSource && entries.any { !it.initialized }) {
                    source.run {
                        entries.map { video ->
                            if (video.videoUrl == "null") video.copy(videoUrl = getVideoUrl(video)) else video
                        }.sortVideos()
                    }
                } else {
                    entries
                }
            }
            HosterState.Ready(hoster.hosterName, videos, List(videos.size) { Video.State.Queue })
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            HosterState.Error(hoster.hosterName)
        }
    }
}

internal fun Episode.toSourceEpisode(): SEpisode = SEpisode.create().also {
    it.url = url
    it.name = name
    it.date_upload = dateUpload
    it.episode_number = episodeNumber.toFloat()
    it.fillermark = fillermark
    it.scanlator = scanlator
    it.summary = summary
    it.preview_url = previewUrl
}
