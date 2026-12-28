package mihon.anime.domain.manga.model

import eu.kanade.tachiyomi.animesource.model.AnimeUpdateStrategy
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import tachiyomi.anime.domain.manga.model.Manga

fun SAnime.toDomainManga(sourceId: Long): Manga {
    return Manga.create().copy(
        url = url,
        // SY -->
        ogTitle = title,
        ogArtist = artist,
        ogAuthor = author,
        ogDescription = description,
        ogGenre = getGenres(),
        ogStatus = status.toLong(),
        ogThumbnailUrl = thumbnail_url,
        // SY <--
        // AY -->
        backgroundUrl = background_url,
        // <-- AY
        updateStrategy = when (update_strategy) {
            AnimeUpdateStrategy.ALWAYS_UPDATE -> UpdateStrategy.ALWAYS_UPDATE
            AnimeUpdateStrategy.ONLY_FETCH_ONCE -> UpdateStrategy.ONLY_FETCH_ONCE
        },
        // AY -->
        fetchType = fetch_type,
        seasonNumber = season_number,
        // <-- AY
        initialized = initialized,
        source = sourceId,
    )
}
