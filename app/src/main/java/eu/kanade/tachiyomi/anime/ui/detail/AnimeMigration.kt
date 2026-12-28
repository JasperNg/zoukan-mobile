package eu.kanade.tachiyomi.anime.ui.detail

import eu.kanade.tachiyomi.animesource.model.FetchType
import tachiyomi.anime.data.AnimeDatabaseHandler
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.category.interactor.GetCategories
import tachiyomi.anime.domain.chapter.repository.ChapterRepository
import tachiyomi.anime.domain.episode.interactor.GetEpisodesByAnimeId
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.episode.model.EpisodeUpdate
import tachiyomi.anime.domain.manga.model.AnimeUpdate
import tachiyomi.anime.domain.manga.repository.MangaRepository
import tachiyomi.anime.domain.season.interactor.GetAnimeSeasonsByParentId
import tachiyomi.anime.domain.track.repository.TrackRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal enum class MigrationPart { Episodes, Categories, Tracking, Notes }

/**
 * Match numbered episodes across sources and specials by name. Multiple releases of an episode
 * may have different flags. Preserve positive flags and the furthest position on either source.
 */
internal fun migrationEpisodeUpdates(previous: List<Episode>, destination: List<Episode>): List<EpisodeUpdate> {
    val numbers = previous.filter { it.isRecognizedNumber }.groupBy { it.episodeNumber }
    val specials = previous.filter { !it.isRecognizedNumber && it.name.isNotBlank() }.groupBy { it.name.trim().lowercase() }
    return destination.mapNotNull { episode ->
        val matches = if (episode.isRecognizedNumber) {
            numbers[episode.episodeNumber]
        } else {
            specials[episode.name.trim().lowercase()]
        } ?: return@mapNotNull null
        val furthest = matches.maxBy { it.lastSecondSeen }
        val seen = matches.any { it.seen } && !episode.seen
        val bookmark = matches.any { it.bookmark } && !episode.bookmark
        val filler = matches.any { it.fillermark } && !episode.fillermark
        val resume = !seen && !episode.seen && furthest.lastSecondSeen > episode.lastSecondSeen
        if (!seen && !bookmark && !filler && !resume) return@mapNotNull null
        EpisodeUpdate(
            id = episode.id,
            read = true.takeIf { seen },
            bookmark = true.takeIf { bookmark },
            fillermark = true.takeIf { filler },
            lastPageRead = when {
                seen -> 0
                resume -> furthest.lastSecondSeen
                else -> null
            },
            totalPages = furthest.totalSeconds.takeIf { resume && it > 0 && episode.totalSeconds <= 0 },
        )
    }
}

internal class AnimeMigration(
    private val database: AnimeDatabaseHandler = Injekt.get(),
    private val anime: MangaRepository = Injekt.get(),
    private val episodes: ChapterRepository = Injekt.get(),
    private val getEpisodes: GetEpisodesByAnimeId = Injekt.get(),
    private val getSeasons: GetAnimeSeasonsByParentId = Injekt.get(),
    private val categories: GetCategories = Injekt.get(),
    private val tracks: TrackRepository = Injekt.get(),
) {
    suspend fun seasons(id: Long) = getSeasons.await(id).map { it.anime }

    suspend fun migrate(
        previous: Anime,
        target: Anime,
        replace: Boolean,
        parts: Set<MigrationPart>,
        source: AnimeDetailSource,
    ) {
        require(previous.id != target.id && previous.fetchType == target.fetchType)
        // Keep network requests outside the write transaction. Only fetch child seasons with local state.
        val pairs = when {
            MigrationPart.Episodes !in parts -> emptyList()
            target.fetchType == FetchType.Episodes -> listOf(previous.id to target.id)
            else -> {
                val next = seasons(target.id)
                seasons(previous.id).mapNotNull { old ->
                    val match = next.singleOrNull { old.seasonNumber >= 0 && it.seasonNumber == old.seasonNumber }
                        ?: next.singleOrNull { it.ogTitle.equals(old.ogTitle, ignoreCase = true) }
                        ?: return@mapNotNull null
                    if (getEpisodes.await(old.id).none { it.seen || it.bookmark || it.fillermark || it.lastSecondSeen > 0 }) {
                        return@mapNotNull null
                    }
                    if (getEpisodes.await(match.id).isEmpty()) source.fetch(match, manual = true)
                    old.id to match.id
                }
            }
        }
        database.await(inTransaction = true) {
            val old = anime.getMangaById(previous.id)
            val next = anime.getMangaById(target.id)
            check(old.favorite)
            for ((from, to) in pairs) {
                val updates = migrationEpisodeUpdates(episodes.getChapterByMangaId(from), episodes.getChapterByMangaId(to))
                episodes.updateAll(updates)
            }
            if (MigrationPart.Categories in parts) {
                val combined = categories.await(next.id) + categories.await(old.id)
                anime.setMangaCategories(next.id, combined.filterNot { it.isSystemCategory }.map { it.id }.distinct())
            }
            if (MigrationPart.Tracking in parts) {
                val linked = tracks.getTracksByMangaId(next.id).map { it.trackerId }.toSet()
                tracks.insertAll(
                    tracks.getTracksByMangaId(old.id).filterNot { it.trackerId in linked }
                        .map { it.copy(id = 0, mangaId = next.id) },
                )
            }
            val updates = buildList {
                add(
                    AnimeUpdate(
                        id = next.id,
                        favorite = true,
                        dateAdded = old.dateAdded.takeIf { !next.favorite },
                        chapterFlags = old.chapterFlags.takeIf { !next.favorite },
                        seasonFlags = old.seasonFlags.takeIf { !next.favorite },
                        notes = old.notes.takeIf { MigrationPart.Notes in parts && next.notes.isBlank() },
                    ),
                )
                if (replace) add(AnimeUpdate(id = old.id, favorite = false, dateAdded = 0))
            }
            check(anime.updateAll(updates))
        }
    }
}
