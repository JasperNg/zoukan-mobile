package eu.kanade.tachiyomi.anime.ui.category

import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tachiyomi.anime.domain.category.interactor.CreateCategoryWithName
import tachiyomi.anime.domain.category.interactor.DeleteCategory
import tachiyomi.anime.domain.category.interactor.GetCategories
import tachiyomi.anime.domain.category.interactor.HideCategory
import tachiyomi.anime.domain.category.interactor.RenameCategory
import tachiyomi.anime.domain.category.interactor.ReorderCategory
import tachiyomi.anime.domain.category.model.Category
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class AnimeCategoryScreenModel(
    getCategories: GetCategories = Injekt.get(),
    private val create: CreateCategoryWithName = Injekt.get(),
    private val rename: RenameCategory = Injekt.get(),
    private val hide: HideCategory = Injekt.get(),
    private val reorder: ReorderCategory = Injekt.get(),
    private val delete: DeleteCategory = Injekt.get(),
) : StateScreenModel<AnimeCategoryScreenModel.State>(State()) {

    data class State(
        val categories: List<Category>? = null,
        val failed: Boolean = false,
    )

    init {
        screenModelScope.launch {
            getCategories.subscribe()
                .catch { mutableState.update { it.copy(categories = emptyList(), failed = true) } }
                .collect { all ->
                    mutableState.update { it.copy(categories = all.filterNot(Category::isSystemCategory)) }
                }
        }
    }

    fun createCategory(name: String) {
        val label = name.trim()
        if (label.isBlank() || state.value.categories.orEmpty().any { it.name == label }) return
        change { create.await(label) is CreateCategoryWithName.Result.Success }
    }

    fun renameCategory(category: Category, name: String) {
        val label = name.trim()
        if (category.isSystemCategory || label.isBlank() || state.value.categories.orEmpty().any { it.name == label }) return
        change { rename.await(category, label) == RenameCategory.Result.Success }
    }

    fun hideCategory(category: Category) {
        if (!category.isSystemCategory) change { hide.await(category) == HideCategory.Result.Success }
    }

    fun deleteCategory(id: Long) {
        if (id != Category.UNCATEGORIZED_ID) change { delete.await(id) == DeleteCategory.Result.Success }
    }

    fun changeOrder(category: Category, newIndex: Int) {
        if (category.isSystemCategory || newIndex !in state.value.categories.orEmpty().indices) return
        change { reorder.await(category, newIndex) !is ReorderCategory.Result.InternalError }
    }

    fun clearError() {
        mutableState.update { it.copy(failed = false) }
    }

    private fun change(operation: suspend () -> Boolean) {
        screenModelScope.launch {
            try {
                if (!operation()) mutableState.update { it.copy(failed = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableState.update { it.copy(failed = true) }
            }
        }
    }
}
