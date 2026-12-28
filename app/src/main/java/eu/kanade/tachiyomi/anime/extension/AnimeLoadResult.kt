package eu.kanade.tachiyomi.anime.extension

import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension

sealed interface AnimeLoadResult {
    data class Success(val extension: AnimeExtension.Installed) : AnimeLoadResult
    data class Untrusted(val extension: AnimeExtension.Untrusted) : AnimeLoadResult
    data object Error : AnimeLoadResult
}
