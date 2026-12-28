package tachiyomi.anime.domain.episode.service

import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.chapter.service.getChapterSort

fun getEpisodeSort(
    anime: Anime,
    sortDescending: Boolean = anime.sortDescending(),
) = getChapterSort(anime, sortDescending)
