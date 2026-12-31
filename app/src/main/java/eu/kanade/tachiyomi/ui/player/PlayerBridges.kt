package eu.kanade.tachiyomi.ui.player

import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadManager
import eu.kanade.tachiyomi.anime.preferences.AnimeDownloadPreferences
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.data.download.index.OpenLookupResult
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.episode.interactor.GetEpisodesByAnimeId
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.episode.service.getEpisodeSort
import tachiyomi.anime.domain.track.model.Track
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import uy.kohesive.injekt.Injekt
import java.io.IOException

/** The download manager owns its cache and enforces category and bookmark protection. */
interface PlayerDownloadBridge {
    suspend fun isEpisodeDownloaded(anime: Anime, episode: Episode): Boolean = false

    suspend fun buildLocalVideo(source: AnimeSource, anime: Anime, episode: Episode): Video? = null

    suspend fun confirmedMissing(source: AnimeSource, anime: Anime, episode: Episode): Boolean = false

    suspend fun deleteEpisodeIfNeeded(anime: Anime, episode: Episode) {}

    companion object {
        private val none = object : PlayerDownloadBridge {}

        fun get(): PlayerDownloadBridge =
            Injekt.getInstanceOrNull<PlayerDownloadBridge>(PlayerDownloadBridge::class.java) ?: none
    }
}

internal class AnimePlayerDownloads(
    downloads: Lazy<AnimeDownloadManager>,
    episodes: Lazy<GetEpisodesByAnimeId>,
    private val preferences: AnimeDownloadPreferences,
) : PlayerDownloadBridge {
    private val downloads by downloads
    private val episodes by episodes

    override suspend fun isEpisodeDownloaded(anime: Anime, episode: Episode) =
        downloads.isEpisodeDownloaded(episode.name, episode.scanlator, anime.ogTitle, anime.source)

    private suspend fun lookup(source: AnimeSource, anime: Anime, episode: Episode) = withIOContext {
        try {
            downloads.openVideo(source, anime, episode)
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    override suspend fun buildLocalVideo(source: AnimeSource, anime: Anime, episode: Episode): Video? =
        (lookup(source, anime, episode) as? OpenLookupResult.Found)?.handle

    override suspend fun confirmedMissing(source: AnimeSource, anime: Anime, episode: Episode) =
        lookup(source, anime, episode) is OpenLookupResult.ConfirmedMissing

    override suspend fun deleteEpisodeIfNeeded(anime: Anime, episode: Episode) {
        val slots = preferences.removeAfterReadSlots().get()
        if (slots < 0 || anime.source == LocalAnimeSource.ID || episode.animeId != anime.id || !episode.seen) return
        val candidate = if (slots == 0) {
            episode
        } else {
            val sorted = episodes.await(anime.id).sortedWith(getEpisodeSort(anime, sortDescending = false))
            val current = sorted.indexOfFirst { it.id == episode.id }
            sorted.getOrNull(current - slots) ?: return
        }
        if (candidate.seen && isEpisodeDownloaded(anime, candidate)) {
            downloads.removeEpisodes(listOf(candidate), anime)
        }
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
