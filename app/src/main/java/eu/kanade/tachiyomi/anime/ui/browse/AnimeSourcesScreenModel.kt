package eu.kanade.tachiyomi.anime.ui.browse

import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class AnimeSourcesScreenModel(
    sources: AnimeSourceManager = Injekt.get(),
    private val preferences: AnimeSourcePreferences = Injekt.get(),
    private val extensions: AnimeExtensionManager = Injekt.get(),
) : StateScreenModel<AnimeSourcesScreenModel.State>(State()) {

    data class State(
        val sources: List<AnimeCatalogueSource> = emptyList(),
        val languages: Set<String> = emptySet(),
        val hidden: Set<String> = emptySet(),
        val pinned: Set<String> = emptySet(),
        val loading: Boolean = true,
    ) {
        val visible = sources.filter {
            it.id.toString() !in hidden && (it is LocalAnimeSource || it.lang in languages)
        }
    }

    init {
        screenModelScope.launch {
            combine(
                sources.catalogueSources,
                preferences.enabledLanguages().changes(),
                preferences.disabledAnimeSources().changes(),
                preferences.pinnedSources().changes(),
            ) { catalogue, languages, hidden, pinned ->
                State(
                    sources = catalogue.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }),
                    languages = languages,
                    hidden = hidden,
                    pinned = pinned,
                    loading = false,
                )
            }.collect { mutableState.value = it }
        }
    }

    fun togglePin(id: Long) = preferences.pinnedSources().toggleMember(id.toString())

    fun toggleSource(id: Long) = preferences.disabledAnimeSources().toggleMember(id.toString())

    fun toggleLanguage(language: String) = preferences.enabledLanguages().toggleMember(language)

    fun icon(id: Long) = extensions.getAppIconForSource(id)
}
