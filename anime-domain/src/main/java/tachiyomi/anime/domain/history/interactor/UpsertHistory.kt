package tachiyomi.anime.domain.history.interactor

import tachiyomi.anime.domain.history.model.HistoryUpdate
import tachiyomi.anime.domain.history.repository.HistoryRepository

class UpsertHistory(
    private val historyRepository: HistoryRepository,
) {

    suspend fun await(historyUpdate: HistoryUpdate) {
        historyRepository.upsertHistory(historyUpdate)
    }

    // SY -->
    suspend fun awaitAll(historyUpdates: List<HistoryUpdate>) {
        historyRepository.upsertHistory(historyUpdates)
    }
    // SY <--
}
