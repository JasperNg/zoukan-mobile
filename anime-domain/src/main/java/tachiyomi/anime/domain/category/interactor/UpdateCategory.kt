package tachiyomi.anime.domain.category.interactor

import tachiyomi.anime.domain.category.model.CategoryUpdate
import tachiyomi.anime.domain.category.repository.CategoryRepository
import tachiyomi.core.common.util.lang.withNonCancellableContext

class UpdateCategory(
    private val categoryRepository: CategoryRepository,
) {

    suspend fun await(payload: CategoryUpdate): Result = withNonCancellableContext {
        try {
            categoryRepository.updatePartial(payload)
            Result.Success
        } catch (e: Exception) {
            Result.Error(e)
        }
    }

    sealed interface Result {
        data object Success : Result
        data class Error(val error: Exception) : Result
    }
}
