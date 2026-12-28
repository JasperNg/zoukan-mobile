package eu.kanade.tachiyomi.anime.ui.browse

import eu.kanade.tachiyomi.anime.preferences.AnimeLibraryPreferences
import eu.kanade.tachiyomi.anime.ui.category.AnimeCategoryScreenModel
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.category.interactor.CreateCategoryWithName
import tachiyomi.anime.domain.category.interactor.DeleteCategory
import tachiyomi.anime.domain.category.interactor.GetCategories
import tachiyomi.anime.domain.category.interactor.HideCategory
import tachiyomi.anime.domain.category.interactor.RenameCategory
import tachiyomi.anime.domain.category.interactor.ReorderCategory
import tachiyomi.anime.domain.category.model.Category
import tachiyomi.anime.domain.category.model.CategoryUpdate
import tachiyomi.anime.domain.category.repository.CategoryRepository
import tachiyomi.anime.domain.download.service.DownloadPreferences
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.core.common.preference.PreferenceStore

internal class AnimeCategoryScreenModelTest : AnimeScreenModelTest() {
    @Test
    fun `anime categories can be created renamed reordered hidden restored and deleted without exposing system category`() {
        val system = Category(0, "Default", -1, 0, false)
        val rows = MutableStateFlow(listOf(system))
        fun applyUpdates(updates: List<CategoryUpdate>) {
            rows.value = rows.value.map { category ->
                val update = updates.find { it.id == category.id } ?: return@map category
                category.copy(
                    name = update.name ?: category.name,
                    order = update.order ?: category.order,
                    hidden = update.hidden ?: category.hidden,
                )
            }.sortedBy { it.order }
        }
        val repository = mockk<CategoryRepository> {
            every { getAllAsFlow() } returns rows
            coEvery { getAll() } coAnswers { rows.value }
            coEvery { insert(any()) } coAnswers {
                val id = rows.value.size.toLong()
                rows.value += firstArg<Category>().copy(id = id)
                id
            }
            coEvery { updatePartial(any<CategoryUpdate>()) } coAnswers { applyUpdates(listOf(firstArg())) }
            coEvery { updatePartial(any<List<CategoryUpdate>>()) } coAnswers { applyUpdates(firstArg()) }
            coEvery { delete(any()) } coAnswers {
                val id = firstArg<Long>()
                rows.value = rows.value.filterNot { it.id == id }
            }
        }
        val prefs = mockk<PreferenceStore> {
            every { getStringSet(any(), any()) } answers { InMemoryPreference("ids", null, emptySet<String>()) }
            every { getInt(any(), any()) } answers { InMemoryPreference("default", null, -1) }
            every { getBoolean(any(), any()) } answers { InMemoryPreference("boolean", null, false) }
        }
        val model = screenModel {
            AnimeCategoryScreenModel(
                GetCategories(repository),
                CreateCategoryWithName(repository, AnimeLibraryPreferences(InMemoryPreferenceStore())),
                RenameCategory(repository),
                HideCategory(repository),
                ReorderCategory(repository),
                DeleteCategory(repository, AnimeLibraryPreferences(prefs), DownloadPreferences(prefs)),
            )
        }

        fun categories() = requireNotNull(model.state.value.categories)
        categories() shouldBe emptyList<Category>()
        model.createCategory(" Watching ")
        model.createCategory("Watching")
        model.createCategory("Completed")
        categories().map { it.name } shouldBe listOf("Watching", "Completed")
        model.renameCategory(categories().first(), "Current")
        model.changeOrder(categories().last(), 0)
        categories().map { it.name } shouldBe listOf("Completed", "Current")
        model.hideCategory(categories().first())
        categories().first().hidden shouldBe true
        model.hideCategory(categories().first())
        categories().first().hidden shouldBe false
        model.deleteCategory(categories().first().id)
        categories().single().name shouldBe "Current"
        model.deleteCategory(system.id)
        model.hideCategory(system)
        coVerify(exactly = 0) { repository.delete(0) }
        model.state.value.failed shouldBe false
    }
}
