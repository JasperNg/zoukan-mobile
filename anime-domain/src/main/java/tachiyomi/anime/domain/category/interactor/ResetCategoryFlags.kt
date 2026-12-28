package tachiyomi.anime.domain.category.interactor

import tachiyomi.anime.domain.category.repository.CategoryRepository
import tachiyomi.anime.domain.library.model.plus
import tachiyomi.anime.domain.library.service.LibraryPreferences

class ResetCategoryFlags(
    private val preferences: LibraryPreferences,
    private val categoryRepository: CategoryRepository,
) {

    suspend fun await() {
        val sort = preferences.sortingMode().get()
        categoryRepository.updateAllFlags(sort.type + sort.direction)
    }
}
