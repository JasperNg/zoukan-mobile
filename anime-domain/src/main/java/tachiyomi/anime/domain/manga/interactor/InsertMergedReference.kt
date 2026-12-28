package tachiyomi.anime.domain.manga.interactor

import tachiyomi.anime.domain.manga.model.MergedMangaReference
import tachiyomi.anime.domain.manga.repository.MangaMergeRepository

class InsertMergedReference(
    private val mangaMergedRepository: MangaMergeRepository,
) {

    suspend fun await(reference: MergedMangaReference): Long? {
        return mangaMergedRepository.insert(reference)
    }

    suspend fun awaitAll(references: List<MergedMangaReference>) {
        mangaMergedRepository.insertAll(references)
    }
}
