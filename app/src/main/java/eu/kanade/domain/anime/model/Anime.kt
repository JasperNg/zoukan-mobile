package eu.kanade.domain.anime.model

import eu.kanade.tachiyomi.animesource.model.AnimeUpdateStrategy
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.episode.model.Episode

/** Extensions need the original source metadata even when the user has customized a library entry. */
fun Anime.toSAnime(): SAnime = SAnime.create().also {
    it.url = url
    it.title = ogTitle
    it.artist = ogArtist
    it.author = ogAuthor
    it.description = ogDescription
    it.genre = ogGenre?.joinToString()
    it.status = ogStatus.toInt()
    it.thumbnail_url = ogThumbnailUrl
    it.background_url = backgroundUrl
    it.fetch_type = fetchType
    it.season_number = seasonNumber
    it.update_strategy = when (updateStrategy) {
        UpdateStrategy.ALWAYS_UPDATE -> AnimeUpdateStrategy.ALWAYS_UPDATE
        UpdateStrategy.ONLY_FETCH_ONCE -> AnimeUpdateStrategy.ONLY_FETCH_ONCE
    }
    it.initialized = initialized
}

fun Episode.toSEpisode(): SEpisode = SEpisode.create().also {
    it.url = url
    it.name = name
    it.date_upload = dateUpload
    it.episode_number = episodeNumber.toFloat()
    it.fillermark = fillermark
    it.scanlator = scanlator
    it.summary = summary
    it.preview_url = previewUrl
}

fun Episode.copyFromSEpisode(episode: SEpisode): Episode = copy(
    name = episode.name,
    url = episode.url,
    dateUpload = episode.date_upload,
    chapterNumber = episode.episode_number.toDouble(),
    fillermark = episode.fillermark,
    scanlator = episode.scanlator?.trim()?.ifBlank { null },
    summary = episode.summary?.ifBlank { null },
    previewUrl = episode.preview_url?.ifBlank { null },
)
