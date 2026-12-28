package tachiyomi.anime.domain.category.interactor

import tachiyomi.anime.domain.library.model.LibraryDisplayMode
import tachiyomi.anime.domain.library.service.LibraryPreferences

class SetDisplayMode(
    private val preferences: LibraryPreferences,
) {

    fun await(display: LibraryDisplayMode) {
        preferences.displayMode().set(display)
    }
}
