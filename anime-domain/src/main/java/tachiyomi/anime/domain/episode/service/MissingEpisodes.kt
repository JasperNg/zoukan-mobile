package tachiyomi.anime.domain.episode.service

import tachiyomi.anime.domain.chapter.service.calculateChapterGap
import tachiyomi.anime.domain.chapter.service.missingChaptersCount
import tachiyomi.anime.domain.episode.model.Episode

fun List<Double>.missingEntriesCount(): Int = missingChaptersCount()

fun calculateEpisodeGap(higherEpisode: Episode?, lowerEpisode: Episode?): Int =
    calculateChapterGap(higherEpisode, lowerEpisode)

fun calculateEpisodeGap(higherEpisodeNumber: Double, lowerEpisodeNumber: Double): Int =
    calculateChapterGap(higherEpisodeNumber, lowerEpisodeNumber)
