package eu.kanade.tachiyomi.anime.ui.browse

import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.domain.anime.extension.interactor.GetAnimeExtensionLanguages
import eu.kanade.domain.anime.extension.interactor.GetAnimeExtensionsByType
import eu.kanade.domain.anime.extension.interactor.RefreshAnimeExtensionStores
import eu.kanade.domain.anime.extension.model.AnimeExtensions
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import eu.kanade.tachiyomi.anime.ui.detail.AnimeLoadObserver
import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import eu.kanade.tachiyomi.extension.model.InstallStep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.getAndSet
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class AnimeExtensionsScreenModel(
    private val manager: AnimeExtensionManager = Injekt.get(),
    private val getExtensions: GetAnimeExtensionsByType = Injekt.get(),
    private val getLanguages: GetAnimeExtensionLanguages = Injekt.get(),
    private val preferences: AnimeSourcePreferences = Injekt.get(),
    private val refreshStores: RefreshAnimeExtensionStores = Injekt.get(),
) : StateScreenModel<AnimeExtensionsScreenModel.State>(State()) {

    data class State(
        val extensions: AnimeExtensions? = null,
        val languages: List<String> = emptyList(),
        val enabledLanguages: Set<String> = emptySet(),
        val installs: Map<String, InstallStep> = emptyMap(),
        val refreshing: Boolean = false,
        val error: String? = null,
        val loadError: String? = null,
    )

    private var loaded = false
    private val installs = mutableMapOf<String, Job>()

    private val observer = AnimeLoadObserver(
        scope = screenModelScope,
        setError = { error -> mutableState.update { it.copy(loadError = error) } },
    ) {
        combine(
            getExtensions.subscribe(),
            getLanguages.subscribe(),
            preferences.enabledLanguages().changes(),
        ) { extensions, languages, enabled -> Triple(extensions, languages, enabled) }
            .collect { (extensions, languages, enabled) ->
                mutableState.update {
                    it.copy(extensions = extensions, languages = languages, enabledLanguages = enabled)
                }
            }
    }

    fun retry() = observer.retry()

    // The parent composes all tab descriptors up front. Wait until this page is shown before fetching an index.
    fun load() {
        if (!loaded && manager.availableExtensionsFlow.value.isEmpty()) refresh(updateStores = false)
        loaded = true
    }

    fun refresh(updateStores: Boolean = true) {
        if (state.value.loadError != null) retry()
        if (state.value.refreshing) return
        mutableState.update { it.copy(refreshing = true, error = null) }
        perform {
            try {
                if (updateStores) refreshStores() else manager.findAvailableExtensions()
            } finally {
                mutableState.update { it.copy(refreshing = false) }
            }
        }
    }

    fun toggleLanguage(language: String) {
        preferences.enabledLanguages().toggleMember(language)
    }

    fun install(extension: AnimeExtension) {
        val pkg = extension.pkgName
        if (extension is AnimeExtension.Untrusted || pkg in state.value.installs) return
        // Reserve the package before the installer's IO flow sends its first event.
        mutableState.update { it.copy(installs = it.installs + (pkg to InstallStep.Pending)) }
        val job = perform {
            try {
                val steps = when (extension) {
                    is AnimeExtension.Available -> manager.installExtension(extension)
                    is AnimeExtension.Installed -> manager.updateExtension(extension)
                }
                steps.collect { step ->
                    if (step == InstallStep.Error) {
                        mutableState.update { it.copy(error = extension.name) }
                    }
                    mutableState.update { it.copy(installs = it.installs + (pkg to step)) }
                }
            } finally {
                installs.remove(pkg)
                mutableState.update { it.copy(installs = it.installs - pkg) }
            }
        }
        if (job.isActive) installs[pkg] = job
    }

    fun cancel(extension: AnimeExtension) {
        manager.cancelInstallUpdateExtension(extension)
        installs[extension.pkgName]?.cancel()
    }

    fun uninstall(extension: AnimeExtension) {
        perform { withContext(Dispatchers.IO) { manager.uninstallExtension(extension) } }
    }

    fun trust(extension: AnimeExtension.Untrusted) {
        perform { withContext(Dispatchers.IO) { manager.trust(extension) } }
    }

    fun clearError() {
        mutableState.update { it.copy(error = null) }
    }

    private fun perform(block: suspend () -> Unit): Job {
        return screenModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update { it.copy(error = e.message ?: e.toString()) }
            }
        }
    }
}

internal fun Preference<Set<String>>.toggleMember(value: String) {
    getAndSet { if (value in it) it - value else it + value }
}
