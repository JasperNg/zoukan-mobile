package tachiyomi.anime.domain.manga.interactor

import aniyomi.domain.anime.SeasonAnime
import eu.kanade.tachiyomi.animesource.model.FetchType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.shareIn
import tachiyomi.anime.domain.chapter.model.Chapter
import tachiyomi.anime.domain.chapter.repository.ChapterRepository
import tachiyomi.anime.domain.manga.model.Manga
import tachiyomi.anime.domain.manga.repository.MangaRepository

class GetMangaWithChaptersAndSeasons(
    private val mangaRepository: MangaRepository,
    private val chapterRepository: ChapterRepository,
) {

    suspend fun subscribe(
        id: Long,
        applyFilter: Boolean = false,
    ): Flow<Triple<Manga, List<Chapter>, List<SeasonAnime>>> = channelFlow {
        val titles = mangaRepository.getMangaByIdAsFlow(id).shareIn(this, SharingStarted.Lazily, replay = 1)
        titles.distinctUntilChangedBy { it.id to it.fetchType }.flatMapLatest { entry ->
            // Keep metadata live without restarting the list or pairing it with a different fetch type.
            val current = titles.filter { it.id == entry.id && it.fetchType == entry.fetchType }
            when (entry.fetchType) {
                FetchType.Episodes -> current.combine(
                    chapterRepository.getChapterByMangaIdAsFlow(entry.id, applyFilter),
                ) { manga, chapters -> Triple(manga, chapters, emptyList<SeasonAnime>()) }
                FetchType.Seasons -> current.combine(
                    mangaRepository.getAnimeSeasonsByIdAsFlow(entry.id),
                ) { manga, seasons -> Triple(manga, emptyList<Chapter>(), seasons) }
            }
        }.collect { send(it) }
    }

    suspend fun awaitManga(id: Long): Manga {
        return mangaRepository.getMangaById(id)
    }

    suspend fun awaitChapters(id: Long, applyFilter: Boolean = false): List<Chapter> {
        return chapterRepository.getChapterByMangaId(id, applyFilter)
    }

    // AY -->
    suspend fun awaitSeasons(id: Long): List<SeasonAnime> {
        return mangaRepository.getAnimeSeasonsById(id)
    }
    // <-- AY
}
