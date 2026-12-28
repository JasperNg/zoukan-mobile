package tachiyomi.anime.domain.category.interactor

import logcat.LogPriority
import tachiyomi.anime.domain.category.model.Category
import tachiyomi.anime.domain.category.model.CategoryUpdate
import tachiyomi.anime.domain.category.repository.CategoryRepository
import tachiyomi.core.common.util.lang.withNonCancellableContext
import tachiyomi.core.common.util.system.logcat

class HideCategory(
    private val categoryRepository: CategoryRepository,
) {

    suspend fun await(category: Category) = withNonCancellableContext {
        val update = CategoryUpdate(
            id = category.id,
            hidden = !category.hidden,
        )

        try {
            categoryRepository.updatePartial(update)
            Result.Success
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            Result.InternalError(e)
        }
    }

    sealed class Result {
        data object Success : Result()
        data class InternalError(val error: Throwable) : Result()
    }
}
