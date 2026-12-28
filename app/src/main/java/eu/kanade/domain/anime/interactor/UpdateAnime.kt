package eu.kanade.domain.anime.interactor

import eu.kanade.tachiyomi.animesource.model.AnimeUpdateStrategy
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.manga.interactor.FetchInterval
import tachiyomi.anime.domain.manga.model.AnimeUpdate
import tachiyomi.anime.domain.manga.repository.MangaRepository
import java.time.ZonedDateTime

class UpdateAnime(
    private val repository: MangaRepository,
    private val fetchInterval: FetchInterval,
) {
    suspend fun await(update: AnimeUpdate) = repository.update(update)

    suspend fun awaitAll(updates: List<AnimeUpdate>) = repository.updateAll(updates)

    suspend fun awaitUpdateFromSource(anime: Anime, details: SAnime, updateTitle: Boolean = false): Boolean {
        val now = System.currentTimeMillis()
        return await(
            AnimeUpdate(
                id = anime.id,
                title = details.title.takeIf { it.isNotBlank() && (updateTitle || !anime.initialized) },
                author = details.author,
                artist = details.artist,
                genre = details.getGenres(),
                description = details.description,
                status = details.status.toLong(),
                thumbnailUrl = details.thumbnail_url?.takeIf { it.isNotBlank() },
                backgroundUrl = details.background_url?.takeIf { it.isNotBlank() },
                coverLastModified = now.takeIf { !details.thumbnail_url.isNullOrBlank() && details.thumbnail_url != anime.ogThumbnailUrl },
                backgroundLastModified = now.takeIf { !details.background_url.isNullOrBlank() && details.background_url != anime.backgroundUrl },
                updateStrategy = when (details.update_strategy) {
                    AnimeUpdateStrategy.ALWAYS_UPDATE -> UpdateStrategy.ALWAYS_UPDATE
                    AnimeUpdateStrategy.ONLY_FETCH_ONCE -> UpdateStrategy.ONLY_FETCH_ONCE
                },
                fetchType = details.fetch_type.takeUnless { anime.initialized },
                initialized = true,
            ),
        )
    }

    suspend fun recordFetch(
        anime: Anime,
        now: ZonedDateTime,
        window: Pair<Long, Long>,
        manual: Boolean,
        changed: Boolean,
    ) {
        if (changed || manual || anime.fetchInterval == 0 || anime.nextUpdate < window.first) {
            val update = fetchInterval.toMangaUpdate(anime, now, window)
            check(await(update.copy(lastUpdate = now.toInstant().toEpochMilli().takeIf { changed })))
        }
    }
}
