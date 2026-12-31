package eu.kanade.domain.anime.interactor

import tachiyomi.anime.domain.manga.repository.MangaMergeRepository
import tachiyomi.anime.domain.manga.repository.MangaRepository

typealias AnimeDownloadOwner = tachiyomi.anime.domain.manga.repository.AnimeDownloadOwner

class GetAnimeDownloadOwners(
    private val mangaRepository: MangaRepository,
    private val mergeRepository: MangaMergeRepository,
) {
    suspend fun awaitForSeasonParents(parentIds: Collection<Long>): Map<Long, List<AnimeDownloadOwner>> =
        mangaRepository.getSeasonDownloadOwnersByParentIds(parentIds)

    suspend fun awaitForMergedParents(mergeIds: Collection<Long>): Map<Long, List<AnimeDownloadOwner>> =
        mergeRepository.getMergedDownloadOwnersByMergeIds(mergeIds)

    suspend fun awaitForEpisodes(episodeIds: Collection<Long>): Map<Long, AnimeDownloadOwner> =
        mangaRepository.getEpisodeDownloadOwnersByEpisodeIds(episodeIds)
}
