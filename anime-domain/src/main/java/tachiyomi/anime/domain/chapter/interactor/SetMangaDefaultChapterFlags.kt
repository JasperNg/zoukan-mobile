package tachiyomi.anime.domain.chapter.interactor

import tachiyomi.anime.domain.library.service.LibraryPreferences
import tachiyomi.anime.domain.manga.interactor.GetFavorites
import tachiyomi.anime.domain.manga.interactor.SetMangaChapterFlags
import tachiyomi.anime.domain.manga.model.Manga
import tachiyomi.core.common.util.lang.withNonCancellableContext

class SetMangaDefaultChapterFlags(
    private val libraryPreferences: LibraryPreferences,
    private val setMangaChapterFlags: SetMangaChapterFlags,
    private val getFavorites: GetFavorites,
) {

    suspend fun await(manga: Manga) {
        withNonCancellableContext {
            with(libraryPreferences) {
                setMangaChapterFlags.awaitSetAllFlags(
                    mangaId = manga.id,
                    unreadFilter = filterChapterByRead().get(),
                    downloadedFilter = filterChapterByDownloaded().get(),
                    bookmarkedFilter = filterChapterByBookmarked().get(),
                    // AY -->
                    fillermarkedFilter = filterChapterByFillermarked().get(),
                    // <-- AY
                    sortingMode = sortChapterBySourceOrNumber().get(),
                    sortingDirection = sortChapterByAscendingOrDescending().get(),
                    displayMode = displayChapterByNameOrNumber().get(),
                    // AY -->
                    showPreviews = showEpisodeThumbnailPreviews().get(),
                    showSummaries = showEpisodeSummaries().get(),
                    // <-- AY
                )
            }
        }
    }

    suspend fun awaitAll() {
        withNonCancellableContext {
            getFavorites.await().forEach { await(it) }
        }
    }
}
