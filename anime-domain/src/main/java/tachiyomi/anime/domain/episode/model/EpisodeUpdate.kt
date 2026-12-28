package tachiyomi.anime.domain.episode.model

import tachiyomi.anime.domain.chapter.model.ChapterUpdate
import tachiyomi.anime.domain.chapter.model.toChapterUpdate

typealias EpisodeUpdate = ChapterUpdate
fun Episode.toEpisodeUpdate() = toChapterUpdate()
