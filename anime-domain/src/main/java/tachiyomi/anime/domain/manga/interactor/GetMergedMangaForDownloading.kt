package tachiyomi.anime.domain.manga.interactor

import tachiyomi.anime.domain.manga.model.Manga
import tachiyomi.anime.domain.manga.repository.MangaMergeRepository

class GetMergedMangaForDownloading(
    private val mangaMergeRepository: MangaMergeRepository,
) {

    suspend fun await(mergeId: Long): List<Manga> {
        return mangaMergeRepository.getMergeMangaForDownloading(mergeId)
    }
}
