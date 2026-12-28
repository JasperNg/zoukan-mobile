package tachiyomi.anime.domain.source.interactor

import kotlinx.coroutines.flow.Flow
import tachiyomi.anime.domain.source.model.FeedSavedSearch
import tachiyomi.anime.domain.source.repository.FeedSavedSearchRepository

class GetFeedSavedSearchGlobal(
    private val feedSavedSearchRepository: FeedSavedSearchRepository,
) {

    suspend fun await(): List<FeedSavedSearch> {
        return feedSavedSearchRepository.getGlobal()
    }

    fun subscribe(): Flow<List<FeedSavedSearch>> {
        return feedSavedSearchRepository.getGlobalAsFlow()
    }
}
