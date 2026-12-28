package tachiyomi.anime.domain.chapter.interactor

import logcat.LogPriority
import tachiyomi.anime.domain.chapter.model.Chapter
import tachiyomi.anime.domain.chapter.repository.ChapterRepository
import tachiyomi.core.common.util.system.logcat

class GetChaptersByMangaId(
    private val chapterRepository: ChapterRepository,
) {

    suspend fun await(mangaId: Long, applyFilter: Boolean = false): List<Chapter> {
        return try {
            chapterRepository.getChapterByMangaId(mangaId, applyFilter)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            emptyList()
        }
    }
}
