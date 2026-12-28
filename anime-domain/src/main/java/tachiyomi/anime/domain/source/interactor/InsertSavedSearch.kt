package tachiyomi.anime.domain.source.interactor

import logcat.LogPriority
import logcat.asLog
import tachiyomi.anime.domain.source.model.SavedSearch
import tachiyomi.anime.domain.source.repository.SavedSearchRepository
import tachiyomi.core.common.util.system.logcat

class InsertSavedSearch(
    private val savedSearchRepository: SavedSearchRepository,
) {

    suspend fun await(savedSearch: SavedSearch): Long? {
        return try {
            savedSearchRepository.insert(savedSearch)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR) { e.asLog() }
            null
        }
    }

    suspend fun awaitAll(savedSearch: List<SavedSearch>) {
        try {
            savedSearchRepository.insertAll(savedSearch)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR) { e.asLog() }
        }
    }
}
