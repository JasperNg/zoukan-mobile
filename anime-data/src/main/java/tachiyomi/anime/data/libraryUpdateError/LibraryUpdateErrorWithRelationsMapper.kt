package tachiyomi.anime.data.libraryUpdateError

import tachiyomi.anime.domain.libraryUpdateError.model.LibraryUpdateErrorWithRelations

val libraryUpdateErrorWithRelationsMapper:
    (Long, String, Long, Boolean, String?, Long, Long, Long, Long) -> LibraryUpdateErrorWithRelations =
    { mangaId, mangaTitle, mangaSource, favorite, mangaThumbnail, coverLastModified, errorId, messageId, lastUpdate ->
        LibraryUpdateErrorWithRelations(
            mangaId = mangaId,
            mangaTitle = mangaTitle,
            mangaSource = mangaSource,
            favorite = favorite,
            mangaThumbnail = mangaThumbnail,
            coverLastModified = coverLastModified,
            errorId = errorId,
            messageId = messageId,
            lastUpdate = lastUpdate,
        )
    }
