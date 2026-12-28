package eu.kanade.tachiyomi.anime.ui.detail

import cafe.adriel.voyager.core.model.StateScreenModel
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.util.ioCoroutineScope
import eu.kanade.tachiyomi.anime.data.download.AnimeTorrentResolver
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.FetchType
import exh.source.MERGED_SOURCE_ID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import mihon.anime.domain.manga.model.toDomainManga
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal class AnimeMigrationScreenModel(
    private val animeId: Long,
    private val source: AnimeDetailSource = AnimeDetailSource(),
    private val migrate: AnimeMigration = AnimeMigration(),
    private val networkToLocal: NetworkToLocalManga = Injekt.get(),
    private val torrents: AnimeTorrentResolver = Injekt.get(),
) : StateScreenModel<AnimeMigrationScreenModel.State>(State()) {
    data class State(
        val providers: List<AnimeCatalogueSource> = emptyList(),
        val selected: AnimeCatalogueSource? = null,
        val results: List<Anime>? = null,
        val target: Anime? = null,
        val busy: Boolean = false,
        val notice: StringResource? = null,
        val error: String? = null,
        val completed: Long? = null,
    )

    init {
        request {
            source.sources.isInitialized.first { it }
            val sources = source.sources.getVisibleCatalogueSources()
                .filter { it.id != MERGED_SOURCE_ID }
                .sortedBy { it.name.lowercase() }
            mutableState.update { it.copy(providers = sources) }
        }
    }

    fun back() {
        mutableState.update {
            if (it.target != null) {
                it.copy(target = null, error = null, notice = null)
            } else {
                State(providers = it.providers)
            }
        }
    }

    fun search(provider: AnimeCatalogueSource, query: String, current: Anime) = request {
        mutableState.update { it.copy(selected = provider, results = null, target = null) }
        torrents.prepareSource(provider.id)
        val matches = provider.getSearchAnime(1, query.trim(), provider.getFilterList()).animes
            .filterNot { provider.id == current.source && it.url == current.url }
            .distinctBy { it.url }
            .map { it.toDomainManga(provider.id) }
        mutableState.update { it.copy(results = matches) }
    }

    fun select(target: Anime) {
        mutableState.update { it.copy(target = target, error = null, notice = null) }
    }

    fun confirm(current: Anime, replace: Boolean, parts: Set<MigrationPart>) = request {
        val target = state.value.target ?: return@request
        val local = if (target.id > 0) target else networkToLocal(target, updateInfo = false)
        require(current.id == animeId && local.id != animeId)
        val next = source.fetch(local, manual = true)
        when {
            current.fetchType == next.fetchType -> {
                migrate.migrate(current, next, replace, parts, source)
                mutableState.update { it.copy(completed = next.id) }
            }
            next.fetchType == FetchType.Seasons -> {
                val seasons = migrate.seasons(next.id).filterNot { it.id == current.id }
                mutableState.update {
                    it.copy(results = seasons, target = null, notice = AYMR.strings.label_cant_migrate_episode)
                }
            }
            else -> mutableState.update { it.copy(notice = AYMR.strings.label_cant_migrate_season, target = null) }
        }
    }

    private fun request(block: suspend () -> Unit) {
        if (state.value.busy) return
        mutableState.update { it.copy(busy = true, error = null, notice = null) }
        ioCoroutineScope.launch {
            try {
                block()
            } catch (e: Throwable) {
                e.rethrowIfFatal()
                mutableState.update { it.copy(error = e.localizedMessage, notice = MR.strings.unknown_error) }
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
    }
}
