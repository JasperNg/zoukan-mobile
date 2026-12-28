package tachiyomi.anime.domain.chapter.interactor

import logcat.LogPriority
import tachiyomi.anime.domain.chapter.model.Chapter
import tachiyomi.anime.domain.chapter.repository.ChapterRepository
import tachiyomi.core.common.util.system.logcat

class GetChapter(
    private val chapterRepository: ChapterRepository,
) {

    suspend fun await(id: Long): Chapter? {
        return try {
            chapterRepository.getChapterById(id)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            null
        }
    }

    suspend fun await(url: String, mangaId: Long): Chapter? {
        return try {
            chapterRepository.getChapterByUrlAndMangaId(url, mangaId)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            null
        }
    }
}
