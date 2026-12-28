package tachiyomi.anime.domain.manga.interactor

import tachiyomi.anime.domain.library.model.LibraryManga
import tachiyomi.anime.domain.manga.repository.MangaRepository

class GetReadMangaNotInLibraryView(
    private val mangaRepository: MangaRepository,
) {

    suspend fun await(): List<LibraryManga> {
        return mangaRepository.getReadMangaNotInLibraryView()
    }
}
