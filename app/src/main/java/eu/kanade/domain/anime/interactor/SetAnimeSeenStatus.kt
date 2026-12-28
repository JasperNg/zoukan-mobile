package eu.kanade.domain.anime.interactor

import eu.kanade.domain.anime.track.AnimeTrackSync
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadManager
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.chapter.repository.ChapterRepository
import tachiyomi.anime.domain.download.service.DownloadPreferences
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.episode.model.EpisodeUpdate
import tachiyomi.anime.domain.manga.repository.MangaRepository
import tachiyomi.core.common.util.system.logcat

class SetAnimeSeenStatus(
    private val preferences: DownloadPreferences,
    private val animeRepository: MangaRepository,
    private val episodeRepository: ChapterRepository,
    private val downloads: () -> AnimeDownloadManager,
    private val tracking: () -> AnimeTrackSync,
) {
    suspend fun await(seen: Boolean, vararg episodes: Episode, manually: Boolean = true): Result {
        val changed = episodes.filter { if (seen) !it.seen else it.seen || it.lastSecondSeen > 0 }
        if (changed.isEmpty()) return Result.NoEpisodes
        try {
            episodeRepository.updateAll(
                changed.map { EpisodeUpdate(id = it.id, read = seen, lastPageRead = if (seen) null else 0L) },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            return Result.InternalError(e)
        }
        if (seen) {
            for ((animeId, group) in changed.groupBy { it.animeId }) {
                if (manually && preferences.removeAfterMarkedAsRead().get()) {
                    downloads().removeEpisodes(group.map { it.copy(read = true) }, animeRepository.getMangaById(animeId))
                }
                tracking().trackEpisode(group.maxBy { it.episodeNumber }, manually)
            }
        }
        return Result.Success
    }

    suspend fun await(animeId: Long, seen: Boolean) =
        await(seen, *episodeRepository.getChapterByMangaId(animeId).toTypedArray())

    suspend fun await(anime: Anime, seen: Boolean) = await(anime.id, seen)

    sealed interface Result {
        data object Success : Result
        data object NoEpisodes : Result
        data class InternalError(val error: Throwable) : Result
    }
}
