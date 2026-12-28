package tachiyomi.anime.data.libraryUpdateErrorMessage

import tachiyomi.anime.domain.libraryUpdateErrorMessage.model.LibraryUpdateErrorMessage

val LibraryUpdateErrorMessageMapper: (Long, String) -> LibraryUpdateErrorMessage = { id, message ->
    LibraryUpdateErrorMessage(
        id = id,
        message = message,
    )
}
