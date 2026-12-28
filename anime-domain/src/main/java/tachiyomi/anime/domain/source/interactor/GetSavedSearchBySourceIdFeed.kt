package tachiyomi.anime.domain.source.interactor

import tachiyomi.anime.domain.source.model.SavedSearch
import tachiyomi.anime.domain.source.repository.FeedSavedSearchRepository

class GetSavedSearchBySourceIdFeed(
    private val feedSavedSearchRepository: FeedSavedSearchRepository,
) {

    suspend fun await(sourceId: Long): List<SavedSearch> {
        return feedSavedSearchRepository.getBySourceIdFeedSavedSearch(sourceId)
    }
}
