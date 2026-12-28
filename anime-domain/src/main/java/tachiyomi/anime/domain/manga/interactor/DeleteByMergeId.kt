package tachiyomi.anime.domain.manga.interactor

import tachiyomi.anime.domain.manga.repository.MangaMergeRepository

class DeleteByMergeId(
    private val mangaMergeRepository: MangaMergeRepository,
) {

    suspend fun await(id: Long) {
        return mangaMergeRepository.deleteByMergeId(id)
    }
}
