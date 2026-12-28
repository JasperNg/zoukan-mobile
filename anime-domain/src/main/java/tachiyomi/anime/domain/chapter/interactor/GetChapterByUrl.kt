package tachiyomi.anime.domain.chapter.interactor

import logcat.LogPriority
import tachiyomi.anime.domain.chapter.model.Chapter
import tachiyomi.anime.domain.chapter.repository.ChapterRepository
import tachiyomi.core.common.util.system.logcat

class GetChapterByUrl(
    private val chapterRepository: ChapterRepository,
) {

    suspend fun await(url: String): List<Chapter> {
        return try {
            chapterRepository.getChapterByUrl(url)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            emptyList()
        }
    }
}
