package tachiyomi.anime.domain.manga.interactor

import tachiyomi.anime.domain.manga.model.Manga
import tachiyomi.anime.domain.manga.model.MangaWithChapterCount
import tachiyomi.anime.domain.manga.repository.MangaRepository

class GetDuplicateLibraryManga(
    private val mangaRepository: MangaRepository,
) {

    suspend operator fun invoke(manga: Manga): List<MangaWithChapterCount> {
        return mangaRepository.getDuplicateLibraryManga(manga.id, manga.title.lowercase())
    }
}
