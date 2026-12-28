package tachiyomi.anime.domain.manga.interactor

import tachiyomi.anime.domain.manga.model.Manga
import tachiyomi.anime.domain.manga.repository.MangaRepository

class GetAllManga(
    private val mangaRepository: MangaRepository,
) {

    suspend fun await(): List<Manga> {
        return mangaRepository.getAll()
    }
}
