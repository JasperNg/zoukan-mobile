package eu.kanade.tachiyomi.anime.ui.setting

import androidx.compose.runtime.Immutable
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import dev.icerock.moko.resources.StringResource
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tachiyomi.anime.domain.custombuttons.interactor.CreateCustomButton
import tachiyomi.anime.domain.custombuttons.interactor.DeleteCustomButton
import tachiyomi.anime.domain.custombuttons.interactor.GetCustomButtons
import tachiyomi.anime.domain.custombuttons.interactor.ReorderCustomButton
import tachiyomi.anime.domain.custombuttons.interactor.ToggleFavoriteCustomButton
import tachiyomi.anime.domain.custombuttons.interactor.UpdateCustomButton
import tachiyomi.anime.domain.custombuttons.model.CustomButton
import tachiyomi.anime.domain.custombuttons.model.CustomButtonUpdate
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class CustomButtonsScreenModel(
    private val getCustomButtons: GetCustomButtons = Injekt.get(),
    private val createCustomButton: CreateCustomButton = Injekt.get(),
    private val deleteCustomButton: DeleteCustomButton = Injekt.get(),
    private val updateCustomButton: UpdateCustomButton = Injekt.get(),
    private val reorderCustomButton: ReorderCustomButton = Injekt.get(),
    private val toggleFavoriteCustomButton: ToggleFavoriteCustomButton = Injekt.get(),
) : StateScreenModel<CustomButtonScreenState>(CustomButtonScreenState.Loading) {

    private val _events: Channel<CustomButtonEvent> = Channel(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        screenModelScope.launch {
            getCustomButtons.subscribeAll()
                .collectLatest { customButtons ->
                    mutableState.update {
                        CustomButtonScreenState.Success(
                            customButtons = customButtons.toImmutableList(),
                            dialog = (it as? CustomButtonScreenState.Success)?.dialog,
                        )
                    }
                }
        }
    }

    fun createCustomButton(name: String, content: String, longPressContent: String, onStartup: String) {
        val title = name.trim()
        if (!isValid(title, content)) return
        change {
            createCustomButton.await(title, content, longPressContent, onStartup) == CreateCustomButton.Result.Success
        }
    }

    fun togglePrimaryButton(customButton: CustomButton) {
        change { toggleFavoriteCustomButton.await(customButton) == ToggleFavoriteCustomButton.Result.Success }
    }

    fun editCustomButton(update: CustomButtonUpdate) {
        val current = buttons.find { it.id == update.id } ?: return
        val title = update.name?.trim() ?: current.name
        if (!isValid(title, update.content ?: current.content, current.id)) return
        change { updateCustomButton.await(listOf(update.copy(name = title))) == UpdateCustomButton.Result.Success }
    }

    fun deleteCustomButton(customButton: CustomButton) {
        change { deleteCustomButton.await(customButton.id) == DeleteCustomButton.Result.Success }
    }

    fun moveUp(customButton: CustomButton) {
        if (buttons.indexOfFirst { it.id == customButton.id } <= 0) return
        change { reorderCustomButton.moveUp(customButton) !is ReorderCustomButton.Result.InternalError }
    }

    fun moveDown(customButton: CustomButton) {
        if (buttons.indexOfFirst { it.id == customButton.id } !in 0 until buttons.lastIndex) return
        change { reorderCustomButton.moveDown(customButton) !is ReorderCustomButton.Result.InternalError }
    }

    private val buttons get() = (state.value as? CustomButtonScreenState.Success)?.customButtons.orEmpty()

    private fun isValid(name: String, content: String, id: Long? = null) =
        name.isNotBlank() && content.isNotBlank() && buttons.none { it.name == name && it.id != id }

    private fun change(operation: suspend () -> Boolean) {
        screenModelScope.launch {
            try {
                if (!operation()) _events.send(CustomButtonEvent.InternalError)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _events.send(CustomButtonEvent.InternalError)
            }
        }
    }

    fun showDialog(dialog: CustomButtonDialog) {
        mutableState.update {
            when (it) {
                CustomButtonScreenState.Loading -> it
                is CustomButtonScreenState.Success -> it.copy(dialog = dialog)
            }
        }
    }

    fun dismissDialog() {
        mutableState.update {
            when (it) {
                CustomButtonScreenState.Loading -> it
                is CustomButtonScreenState.Success -> it.copy(dialog = null)
            }
        }
    }
}

sealed interface CustomButtonDialog {
    data object Create : CustomButtonDialog
    data class Edit(val customButton: CustomButton) : CustomButtonDialog
    data class Delete(val customButton: CustomButton) : CustomButtonDialog
}

sealed interface CustomButtonEvent {
    sealed class LocalizedMessage(val stringRes: StringResource) : CustomButtonEvent
    data object InternalError : LocalizedMessage(MR.strings.internal_error)
}

sealed interface CustomButtonScreenState {
    @Immutable
    data object Loading : CustomButtonScreenState

    @Immutable
    data class Success(
        val customButtons: ImmutableList<CustomButton>,
        val dialog: CustomButtonDialog? = null,
    ) : CustomButtonScreenState {
        val isEmpty: Boolean
            get() = customButtons.isEmpty()
    }
}
