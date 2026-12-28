package eu.kanade.tachiyomi.anime.ui.browse

import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import mihon.domain.extension.anime.interactor.AddAnimeExtensionStore
import mihon.domain.extension.anime.interactor.GetAnimeExtensionStores
import mihon.domain.extension.anime.interactor.RemoveAnimeExtensionStore
import mihon.domain.extension.anime.interactor.UpdateAnimeExtensionStores
import mihon.domain.extension.anime.model.AnimeExtensionStore
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class AnimeExtensionStoresScreenModel(
    private val getStores: GetAnimeExtensionStores = Injekt.get(),
    private val addStore: AddAnimeExtensionStore = Injekt.get(),
    private val removeStore: RemoveAnimeExtensionStore = Injekt.get(),
    private val updateStores: UpdateAnimeExtensionStores = Injekt.get(),
    private val extensionManager: AnimeExtensionManager = Injekt.get(),
    initialUrl: String? = null,
) : StateScreenModel<AnimeExtensionStoresScreenModel.State>(State(input = initialUrl)) {

    data class State(
        val stores: List<AnimeExtensionStore>? = null,
        val input: String? = null,
        val deleting: AnimeExtensionStore? = null,
        val processing: Boolean = false,
        val error: String? = null,
    ) {
        // The service resolves index.min.json through repo.json and any index_v2 redirect.
        val indexUrl = input?.trim()?.toHttpUrlOrNull()?.toString()
        val alreadyExists = stores?.any { it.indexUrl == indexUrl } == true
        val canAdd = !processing && stores != null && indexUrl != null && !alreadyExists
    }

    init {
        screenModelScope.launch {
            getStores.subscribe()
                .catch { error -> mutableState.update { it.copy(stores = emptyList(), error = error.message) } }
                .collect { stores -> mutableState.update { it.copy(stores = stores) } }
        }
    }

    fun editUrl(url: String) {
        mutableState.update { it.copy(input = url, error = null) }
    }

    fun confirmDelete(store: AnimeExtensionStore) {
        mutableState.update { it.copy(deleting = store) }
    }

    fun dismissDialog() {
        if (!state.value.processing) mutableState.update { it.copy(input = null, deleting = null, error = null) }
    }

    fun createRepo() {
        val current = state.value
        if (!current.canAdd) return
        changeStores { addStore(requireNotNull(current.indexUrl)).getOrThrow() }
    }

    fun deleteRepo() {
        val store = state.value.deleting ?: return
        changeStores { removeStore(store.indexUrl) }
    }

    fun refreshRepos() = changeStores { updateStores() }

    private fun changeStores(change: suspend () -> Unit) {
        if (state.value.processing) return
        mutableState.update { it.copy(processing = true, error = null) }
        screenModelScope.launch {
            try {
                change()
                mutableState.update { it.copy(input = null, deleting = null) }
                extensionManager.findAvailableExtensions()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update { it.copy(error = e.message ?: e.toString(), deleting = null) }
            } finally {
                mutableState.update { it.copy(processing = false) }
            }
        }
    }
}
