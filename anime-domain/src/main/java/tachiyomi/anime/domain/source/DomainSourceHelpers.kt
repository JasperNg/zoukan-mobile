package tachiyomi.anime.domain.source

import eu.kanade.tachiyomi.animesource.AnimeSource

inline fun <reified T> AnimeSource.anyIs(): Boolean = this is T
