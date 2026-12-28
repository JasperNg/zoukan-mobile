package eu.kanade.tachiyomi.anime.ui.browse

import eu.kanade.tachiyomi.anime.ui.setting.CustomButtonScreenState
import eu.kanade.tachiyomi.anime.ui.setting.CustomButtonsScreenModel
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.custombuttons.interactor.CreateCustomButton
import tachiyomi.anime.domain.custombuttons.interactor.DeleteCustomButton
import tachiyomi.anime.domain.custombuttons.interactor.GetCustomButtons
import tachiyomi.anime.domain.custombuttons.interactor.ReorderCustomButton
import tachiyomi.anime.domain.custombuttons.interactor.ToggleFavoriteCustomButton
import tachiyomi.anime.domain.custombuttons.interactor.UpdateCustomButton
import tachiyomi.anime.domain.custombuttons.model.CustomButton
import tachiyomi.anime.domain.custombuttons.model.CustomButtonUpdate
import tachiyomi.anime.domain.custombuttons.repository.CustomButtonRepository

internal class CustomButtonsScreenModelTest : AnimeScreenModelTest() {

    @Test
    fun `custom buttons retain Lua for each action through create edit reorder favorite and delete`() {
        val repository = Buttons()
        val model = screenModel {
            CustomButtonsScreenModel(
                GetCustomButtons(repository),
                CreateCustomButton(repository),
                DeleteCustomButton(repository),
                UpdateCustomButton(repository),
                ReorderCustomButton(repository),
                ToggleFavoriteCustomButton(repository),
            )
        }
        fun buttons() = (model.state.value as CustomButtonScreenState.Success).customButtons
        model.createCustomButton("  Pause  ", "mp.command('cycle pause')", "-- long", "-- startup")
        model.createCustomButton("Speed", "mp.command('add speed 0.1')", "", "")
        model.createCustomButton("Pause", "ignored", "", "")
        model.createCustomButton("Blank", "  ", "", "")
        buttons().map { it.name } shouldBe listOf("Pause", "Speed")
        buttons().first().longPressContent shouldBe "-- long"
        buttons().first().onStartup shouldBe "-- startup"
        model.editCustomButton(
            CustomButtonUpdate(
                id = 1,
                name = "Play",
                content = "mp.set_property_bool('pause', false)",
                longPressContent = "-- changed",
                onStartup = "-- setup",
            ),
        )
        buttons().first() shouldBe CustomButton(
            1,
            "Play",
            false,
            0,
            "mp.set_property_bool('pause', false)",
            "-- changed",
            "-- setup",
        )
        model.togglePrimaryButton(buttons().first())
        model.togglePrimaryButton(buttons().last())
        buttons().map { it.isFavorite } shouldBe listOf(false, true)
        model.moveUp(buttons().last())
        buttons().map { it.name } shouldBe listOf("Speed", "Play")
        model.moveUp(buttons().first())
        buttons().map { it.sortIndex } shouldBe listOf(0L, 1L)
        model.moveDown(buttons().first())
        buttons().map { it.name } shouldBe listOf("Play", "Speed")
        model.togglePrimaryButton(buttons().last())
        buttons().none { it.isFavorite } shouldBe true
        model.deleteCustomButton(buttons().first())
        buttons().single().sortIndex shouldBe 0L
        buttons().single().name shouldBe "Speed"
    }

    private class Buttons : CustomButtonRepository {
        private val rows = MutableStateFlow<List<CustomButton>>(emptyList())
        private var next = 1L

        override fun subscribeAll() = rows
        override suspend fun getAll() = rows.value

        override suspend fun insertCustomButton(
            name: String,
            sortIndex: Long,
            content: String,
            longPressContent: String,
            onStartup: String,
        ) {
            rows.value += CustomButton(next++, name, false, sortIndex, content, longPressContent, onStartup)
        }

        override suspend fun updatePartialCustomButton(update: CustomButtonUpdate) =
            updatePartialCustomButtons(listOf(update))

        override suspend fun updatePartialCustomButtons(updates: List<CustomButtonUpdate>) {
            rows.value = rows.value.map { button ->
                val update = updates.find { it.id == button.id } ?: return@map button
                button.copy(
                    name = update.name ?: button.name,
                    isFavorite = update.isFavorite ?: button.isFavorite,
                    sortIndex = update.sortIndex ?: button.sortIndex,
                    content = update.content ?: button.content,
                    longPressContent = update.longPressContent ?: button.longPressContent,
                    onStartup = update.onStartup ?: button.onStartup,
                )
            }.sortedBy { it.sortIndex }
        }

        override suspend fun deleteCustomButton(customButtonId: Long) {
            rows.value = rows.value.filterNot { it.id == customButtonId }
        }
    }
}
