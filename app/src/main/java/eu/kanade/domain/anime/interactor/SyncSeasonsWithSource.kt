package eu.kanade.domain.anime.interactor

import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.SAnime
import mihon.anime.domain.manga.model.toDomainManga
import tachiyomi.anime.data.AnimeDatabaseHandler
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.anime.model.NoSeasonsException
import tachiyomi.anime.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.anime.domain.manga.model.AnimeUpdate
import tachiyomi.anime.domain.manga.repository.MangaRepository
import tachiyomi.anime.domain.season.interactor.ShouldUpdateDbSeason
import tachiyomi.anime.domain.season.service.SeasonRecognition
import tachiyomi.source.local.entries.anime.isLocal
import java.time.ZonedDateTime

class SyncSeasonsWithSource(
    private val handler: AnimeDatabaseHandler,
    private val updateAnime: UpdateAnime,
    private val repository: MangaRepository,
    private val networkToLocal: NetworkToLocalManga,
    private val shouldUpdate: ShouldUpdateDbSeason,
) {
    /** Returns all current children in source order for recursive episode updates. */
    suspend fun await(
        rawSourceSeasons: List<SAnime>,
        anime: Anime,
        source: AnimeSource,
        manualFetch: Boolean = false,
        fetchWindow: Pair<Long, Long> = 0L to 0L,
    ): List<Anime> {
        if (rawSourceSeasons.isEmpty() && !source.isLocal()) throw NoSeasonsException()
        val now = ZonedDateTime.now()
        val remote = rawSourceSeasons.distinctBy { it.url }.mapIndexed { index, item ->
            require(item.url != anime.url) { "Anime cannot be its own season" }
            item.toDomainManga(source.id).copy(
                parentId = anime.id,
                seasonSourceOrder = index.toLong(),
                seasonNumber = SeasonRecognition.parseSeasonNumber(anime.ogTitle, item.title, item.season_number),
            )
        }
        val renames = mutableListOf<Pair<Anime, String>>()
        val result = handler.await(inTransaction = true) {
            val old = repository.getChildrenByParentId(anime.id).associateBy { it.url }.toMutableMap()
            val updates = mutableListOf<AnimeUpdate>()
            val local = networkToLocal(remote)
            check(local.size == remote.size) { "Failed to save anime seasons" }
            val children = local.mapIndexed { index, stored ->
                val entry = remote[index]
                val previous = old.remove(entry.url)
                if (previous == null || shouldUpdate.await(previous, entry)) {
                    val before = previous ?: stored
                    if (before.ogTitle != entry.ogTitle) renames += before to entry.ogTitle
                    updates += AnimeUpdate(
                        id = stored.id,
                        parentId = anime.id,
                        title = entry.ogTitle,
                        seasonNumber = entry.seasonNumber,
                        seasonSourceOrder = entry.seasonSourceOrder,
                    )
                }
                stored.copy(
                    parentId = anime.id,
                    ogTitle = entry.ogTitle,
                    seasonNumber = entry.seasonNumber,
                    seasonSourceOrder = entry.seasonSourceOrder,
                )
            }
            if (updates.isNotEmpty()) check(updateAnime.awaitAll(updates))
            if (old.isNotEmpty()) repository.removeParentIdByIds(old.values.map { it.id })
            updateAnime.recordFetch(anime, now, fetchWindow, manualFetch, updates.isNotEmpty() || old.isNotEmpty())
            children
        }
        for ((previous, title) in renames) updateAnime.renameDownload(previous, title)
        return result
    }
}
