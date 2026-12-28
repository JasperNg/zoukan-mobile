package tachiyomi.anime.domain.manga.interactor

import tachiyomi.anime.domain.manga.model.MangaUpdate
import tachiyomi.anime.domain.manga.repository.MangaRepository

class UpdateMangaNotes(
    private val mangaRepository: MangaRepository,
) {

    suspend operator fun invoke(mangaId: Long, notes: String): Boolean {
        return mangaRepository.update(
            MangaUpdate(
                id = mangaId,
                notes = notes,
            ),
        )
    }
}
