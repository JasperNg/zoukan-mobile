package eu.kanade.tachiyomi.ui.player

import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Video
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.track.model.Track
import uy.kohesive.injekt.Injekt

/** The download manager owns its cache, removal policy and deferred file deletion. */
interface PlayerDownloadBridge {
    suspend fun isEpisodeDownloaded(anime: Anime, episode: Episode): Boolean = false

    suspend fun buildLocalVideo(source: AnimeSource, anime: Anime, episode: Episode): Video? = null

    suspend fun deleteEpisodeIfNeeded(anime: Anime, episode: Episode) {}

    companion object {
        private val none = object : PlayerDownloadBridge {}

        fun get(): PlayerDownloadBridge =
            Injekt.getInstanceOrNull<PlayerDownloadBridge>(PlayerDownloadBridge::class.java) ?: none
    }
}

/**
 * Reconcile a linked anime with the tracker after watching. Return the server's
 * updated record for persistence, or null when offline, unlinked or unsupported.
 */
fun interface PlayerTrackBridge {
    suspend fun sync(track: Track, episodeNumber: Double): Track?

    companion object {
        private val none = PlayerTrackBridge { _, _ -> null }

        fun get(): PlayerTrackBridge =
            Injekt.getInstanceOrNull<PlayerTrackBridge>(PlayerTrackBridge::class.java) ?: none
    }
}
