package eu.kanade.domain.anime.service

import tachiyomi.anime.domain.chapter.service.ChapterRecognition

/** Use Anikku's episode parser, including the explicit -2 special-episode sentinel. */
object AnimeEpisodeRecognition {
    fun parseEpisodeNumber(animeTitle: String, episodeName: String, episodeNumber: Double? = null) =
        ChapterRecognition.parseEpisodeNumber(animeTitle, episodeName, episodeNumber)
}
