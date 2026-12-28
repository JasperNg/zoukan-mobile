package tachiyomi.anime.domain.manga.interactor

import tachiyomi.anime.domain.manga.model.CustomMangaInfo
import tachiyomi.anime.domain.manga.repository.CustomMangaRepository

class SetCustomMangaInfo(
    private val customMangaRepository: CustomMangaRepository,
) {

    fun set(mangaInfo: CustomMangaInfo) = customMangaRepository.set(mangaInfo)
}
