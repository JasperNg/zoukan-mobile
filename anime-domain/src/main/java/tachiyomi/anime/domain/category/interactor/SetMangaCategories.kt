package tachiyomi.anime.domain.category.interactor

import logcat.LogPriority
import tachiyomi.anime.domain.manga.repository.MangaRepository
import tachiyomi.core.common.util.system.logcat

class SetMangaCategories(
    private val mangaRepository: MangaRepository,
) {

    suspend fun await(mangaId: Long, categoryIds: List<Long>) {
        try {
            mangaRepository.setMangaCategories(mangaId, categoryIds)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
        }
    }
}
