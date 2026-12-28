package tachiyomi.anime.domain.chapter.interactor

import logcat.LogPriority
import tachiyomi.anime.domain.chapter.model.ChapterUpdate
import tachiyomi.anime.domain.chapter.repository.ChapterRepository
import tachiyomi.core.common.util.system.logcat

class UpdateChapter(
    private val chapterRepository: ChapterRepository,
) {

    suspend fun await(chapterUpdate: ChapterUpdate) {
        try {
            chapterRepository.update(chapterUpdate)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
        }
    }

    suspend fun awaitAll(chapterUpdates: List<ChapterUpdate>) {
        try {
            chapterRepository.updateAll(chapterUpdates)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
        }
    }
}
