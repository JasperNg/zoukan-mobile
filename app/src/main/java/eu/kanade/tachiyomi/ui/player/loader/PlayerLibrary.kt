package eu.kanade.tachiyomi.ui.player.loader

import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.ui.player.PlayerDownloadBridge
import eu.kanade.tachiyomi.ui.player.buildPlaylist
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import exh.source.MERGED_SOURCE_ID
import kotlinx.coroutines.flow.first
import tachiyomi.anime.domain.anime.interactor.GetAnime
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.category.interactor.GetCategories
import tachiyomi.anime.domain.chapter.interactor.GetMergedChaptersByMangaId
import tachiyomi.anime.domain.episode.interactor.GetEpisode
import tachiyomi.anime.domain.episode.interactor.GetEpisodesByAnimeId
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.manga.interactor.GetMergedMangaById
import tachiyomi.anime.domain.source.service.SourceManager
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** A merged entry can switch extension and download directory between episodes. */
internal data class PlayerLibrary(
    val anime: Anime,
    val episodes: List<Episode>,
    val parentTitle: String,
    val categories: String,
    val downloadedOnly: Boolean,
    private val children: Map<Long, Anime>,
    private val sources: SourceManager,
) {
    fun ownerOf(episode: Episode) = children[episode.animeId] ?: anime

    fun sourceOf(episode: Episode): AnimeSource = sources.getOrStub(ownerOf(episode).source)

    suspend fun hostersFor(episode: Episode, downloads: PlayerDownloadBridge) =
        EpisodeLoader.getHosters(episode, ownerOf(episode), sourceOf(episode), downloads, downloadedOnly)

    companion object {
        suspend fun load(
            animeId: Long,
            episodeId: Long,
            preferences: PlayerPreferences,
            downloads: PlayerDownloadBridge,
        ): PlayerLibrary = withIOContext {
            val getAnime = Injekt.get<GetAnime>()
            val anime = checkNotNull(getAnime.await(animeId)) { "Anime unavailable" }
            val selected = checkNotNull(Injekt.get<GetEpisode>().await(episodeId)) { "Episode unavailable" }
            val sources = Injekt.get<SourceManager>()
            sources.isInitialized.first { it }
            val merged = anime.source == MERGED_SOURCE_ID
            val children = if (merged) {
                Injekt.get<GetMergedMangaById>().await(anime.id).associateBy { it.id }
            } else {
                emptyMap()
            }
            require(selected.animeId == anime.id || selected.animeId in children) {
                "Episode does not belong to this anime"
            }
            val applyFilter = preferences.skipFiltered().get()
            val episodes = if (merged) {
                Injekt.get<GetMergedChaptersByMangaId>().await(anime.id, applyFilter = applyFilter)
            } else {
                Injekt.get<GetEpisodesByAnimeId>().await(anime.id, applyFilter)
            }
            val downloadedOnly = Injekt.get<BasePreferences>().downloadedOnly.get()
            val playlist = buildPlaylist(
                anime = anime,
                episodes = episodes,
                selected = selected,
                skipSeen = preferences.skipSeen().get(),
                skipFiltered = applyFilter,
                skipDupe = preferences.skipDupe().get(),
                downloadedOnly = downloadedOnly,
            ) { episode ->
                val owner = children[episode.animeId] ?: anime
                owner.source == LocalAnimeSource.ID || downloads.isEpisodeDownloaded(owner, episode)
            }
            val categories = Injekt.getInstanceOrNull<GetCategories>(GetCategories::class.java)
                ?.await(anime.id)?.joinToString { it.name }.orEmpty()
            PlayerLibrary(
                anime,
                playlist,
                anime.parentId?.let { getAnime.await(it)?.title }.orEmpty(),
                categories,
                downloadedOnly,
                children,
                sources,
            )
        }
    }
}
