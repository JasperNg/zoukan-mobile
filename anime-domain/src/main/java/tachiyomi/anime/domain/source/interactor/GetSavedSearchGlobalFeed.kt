package tachiyomi.anime.domain.source.interactor

import tachiyomi.anime.domain.source.model.SavedSearch
import tachiyomi.anime.domain.source.repository.FeedSavedSearchRepository

class GetSavedSearchGlobalFeed(
    private val feedSavedSearchRepository: FeedSavedSearchRepository,
) {

    suspend fun await(): List<SavedSearch> {
        return feedSavedSearchRepository.getGlobalFeedSavedSearch()
    }
}
