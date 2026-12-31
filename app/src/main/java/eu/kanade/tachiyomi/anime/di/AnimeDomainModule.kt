package eu.kanade.tachiyomi.anime.di

import android.app.Application
import eu.kanade.domain.anime.extension.interactor.GetAnimeExtensionLanguages
import eu.kanade.domain.anime.extension.interactor.GetAnimeExtensionSources
import eu.kanade.domain.anime.extension.interactor.GetAnimeExtensionsByType
import eu.kanade.domain.anime.extension.interactor.RefreshAnimeExtensionStores
import eu.kanade.domain.anime.extension.interactor.TrustAnimeExtension
import eu.kanade.domain.anime.interactor.GetAnimeDownloadOwners
import eu.kanade.domain.anime.interactor.SetAnimeSeenStatus
import eu.kanade.domain.anime.interactor.SyncEpisodesWithSource
import eu.kanade.domain.anime.interactor.SyncSeasonsWithSource
import eu.kanade.domain.anime.interactor.UpdateAnime
import eu.kanade.domain.anime.track.AnimeTrackSync
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadManager
import mihon.anime.domain.chapter.interactor.FilterChaptersForDownload
import mihon.anime.domain.upcoming.interactor.GetUpcomingManga
import mihon.data.extension.anime.repository.AnimeExtensionStoreRepositoryImpl
import mihon.data.extension.anime.service.AnimeExtensionStoreService
import mihon.domain.extension.anime.interactor.AddAnimeExtensionStore
import mihon.domain.extension.anime.interactor.GetAnimeExtensionStoreCountAsFlow
import mihon.domain.extension.anime.interactor.GetAnimeExtensionStores
import mihon.domain.extension.anime.interactor.RemoveAnimeExtensionStore
import mihon.domain.extension.anime.interactor.UpdateAnimeExtensionStores
import mihon.domain.extension.anime.repository.AnimeExtensionStoreRepository
import tachiyomi.anime.data.AndroidAnimeDatabaseHandler
import tachiyomi.anime.data.AnimeDatabaseHandler
import tachiyomi.anime.data.category.CategoryRepositoryImpl
import tachiyomi.anime.data.chapter.ChapterRepositoryImpl
import tachiyomi.anime.data.custombutton.CustomButtonRepositoryImpl
import tachiyomi.anime.data.history.HistoryRepositoryImpl
import tachiyomi.anime.data.libraryUpdateError.LibraryUpdateErrorRepositoryImpl
import tachiyomi.anime.data.libraryUpdateError.LibraryUpdateErrorWithRelationsRepositoryImpl
import tachiyomi.anime.data.libraryUpdateErrorMessage.LibraryUpdateErrorMessageRepositoryImpl
import tachiyomi.anime.data.manga.CustomMangaRepositoryImpl
import tachiyomi.anime.data.manga.MangaMergeRepositoryImpl
import tachiyomi.anime.data.manga.MangaRepositoryImpl
import tachiyomi.anime.data.source.FeedSavedSearchRepositoryImpl
import tachiyomi.anime.data.source.SavedSearchRepositoryImpl
import tachiyomi.anime.data.source.SourceRepositoryImpl
import tachiyomi.anime.data.source.StubSourceRepositoryImpl
import tachiyomi.anime.data.track.TrackRepositoryImpl
import tachiyomi.anime.data.updates.UpdatesRepositoryImpl
import tachiyomi.anime.domain.anime.interactor.SetAnimeSeasonFlags
import tachiyomi.anime.domain.category.interactor.CreateCategoryWithName
import tachiyomi.anime.domain.category.interactor.DeleteCategory
import tachiyomi.anime.domain.category.interactor.GetCategories
import tachiyomi.anime.domain.category.interactor.HideCategory
import tachiyomi.anime.domain.category.interactor.RenameCategory
import tachiyomi.anime.domain.category.interactor.ReorderCategory
import tachiyomi.anime.domain.category.interactor.ResetCategoryFlags
import tachiyomi.anime.domain.category.interactor.SetDisplayMode
import tachiyomi.anime.domain.category.interactor.SetMangaCategories
import tachiyomi.anime.domain.category.interactor.SetSortModeForCategory
import tachiyomi.anime.domain.category.interactor.UpdateCategory
import tachiyomi.anime.domain.category.repository.CategoryRepository
import tachiyomi.anime.domain.chapter.interactor.DeleteChapters
import tachiyomi.anime.domain.chapter.interactor.GetChapter
import tachiyomi.anime.domain.chapter.interactor.GetChapterByUrl
import tachiyomi.anime.domain.chapter.interactor.GetChapterByUrlAndMangaId
import tachiyomi.anime.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.anime.domain.chapter.interactor.GetMergedChaptersByMangaId
import tachiyomi.anime.domain.chapter.interactor.SetMangaDefaultChapterFlags
import tachiyomi.anime.domain.chapter.interactor.ShouldUpdateDbChapter
import tachiyomi.anime.domain.chapter.interactor.UpdateChapter
import tachiyomi.anime.domain.chapter.repository.ChapterRepository
import tachiyomi.anime.domain.custombuttons.interactor.CreateCustomButton
import tachiyomi.anime.domain.custombuttons.interactor.DeleteCustomButton
import tachiyomi.anime.domain.custombuttons.interactor.GetCustomButtons
import tachiyomi.anime.domain.custombuttons.interactor.ReorderCustomButton
import tachiyomi.anime.domain.custombuttons.interactor.ToggleFavoriteCustomButton
import tachiyomi.anime.domain.custombuttons.interactor.UpdateCustomButton
import tachiyomi.anime.domain.custombuttons.repository.CustomButtonRepository
import tachiyomi.anime.domain.history.interactor.GetHistory
import tachiyomi.anime.domain.history.interactor.GetNextChapters
import tachiyomi.anime.domain.history.interactor.GetTotalReadDuration
import tachiyomi.anime.domain.history.interactor.RemoveHistory
import tachiyomi.anime.domain.history.interactor.UpsertHistory
import tachiyomi.anime.domain.history.repository.HistoryRepository
import tachiyomi.anime.domain.libraryUpdateError.interactor.DeleteLibraryUpdateErrors
import tachiyomi.anime.domain.libraryUpdateError.interactor.GetLibraryUpdateErrorWithRelations
import tachiyomi.anime.domain.libraryUpdateError.interactor.GetLibraryUpdateErrors
import tachiyomi.anime.domain.libraryUpdateError.interactor.InsertLibraryUpdateErrors
import tachiyomi.anime.domain.libraryUpdateError.repository.LibraryUpdateErrorRepository
import tachiyomi.anime.domain.libraryUpdateError.repository.LibraryUpdateErrorWithRelationsRepository
import tachiyomi.anime.domain.libraryUpdateErrorMessage.interactor.DeleteLibraryUpdateErrorMessages
import tachiyomi.anime.domain.libraryUpdateErrorMessage.interactor.GetLibraryUpdateErrorMessages
import tachiyomi.anime.domain.libraryUpdateErrorMessage.interactor.InsertLibraryUpdateErrorMessages
import tachiyomi.anime.domain.libraryUpdateErrorMessage.repository.LibraryUpdateErrorMessageRepository
import tachiyomi.anime.domain.manga.interactor.DeleteByMergeId
import tachiyomi.anime.domain.manga.interactor.DeleteMangaById
import tachiyomi.anime.domain.manga.interactor.DeleteMergeById
import tachiyomi.anime.domain.manga.interactor.FetchInterval
import tachiyomi.anime.domain.manga.interactor.GetAllManga
import tachiyomi.anime.domain.manga.interactor.GetCustomMangaInfo
import tachiyomi.anime.domain.manga.interactor.GetDuplicateLibraryManga
import tachiyomi.anime.domain.manga.interactor.GetFavorites
import tachiyomi.anime.domain.manga.interactor.GetLibraryManga
import tachiyomi.anime.domain.manga.interactor.GetManga
import tachiyomi.anime.domain.manga.interactor.GetMangaBySource
import tachiyomi.anime.domain.manga.interactor.GetMangaByUrlAndSourceId
import tachiyomi.anime.domain.manga.interactor.GetMangaWithChaptersAndSeasons
import tachiyomi.anime.domain.manga.interactor.GetMergedManga
import tachiyomi.anime.domain.manga.interactor.GetMergedMangaById
import tachiyomi.anime.domain.manga.interactor.GetMergedMangaForDownloading
import tachiyomi.anime.domain.manga.interactor.GetMergedReferencesById
import tachiyomi.anime.domain.manga.interactor.GetReadMangaNotInLibraryView
import tachiyomi.anime.domain.manga.interactor.InsertMergedReference
import tachiyomi.anime.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.anime.domain.manga.interactor.ResetViewerFlags
import tachiyomi.anime.domain.manga.interactor.SetCustomMangaInfo
import tachiyomi.anime.domain.manga.interactor.SetMangaChapterFlags
import tachiyomi.anime.domain.manga.interactor.UpdateMangaNotes
import tachiyomi.anime.domain.manga.interactor.UpdateMergedSettings
import tachiyomi.anime.domain.manga.repository.CustomMangaRepository
import tachiyomi.anime.domain.manga.repository.MangaMergeRepository
import tachiyomi.anime.domain.manga.repository.MangaRepository
import tachiyomi.anime.domain.season.interactor.GetAnimeSeasonsByParentId
import tachiyomi.anime.domain.season.interactor.SetAnimeDefaultSeasonFlags
import tachiyomi.anime.domain.season.interactor.ShouldUpdateDbSeason
import tachiyomi.anime.domain.source.interactor.CountFeedSavedSearchBySourceId
import tachiyomi.anime.domain.source.interactor.CountFeedSavedSearchGlobal
import tachiyomi.anime.domain.source.interactor.DeleteFeedSavedSearchById
import tachiyomi.anime.domain.source.interactor.DeleteSavedSearchById
import tachiyomi.anime.domain.source.interactor.GetFeedSavedSearchBySourceId
import tachiyomi.anime.domain.source.interactor.GetFeedSavedSearchGlobal
import tachiyomi.anime.domain.source.interactor.GetRemoteManga
import tachiyomi.anime.domain.source.interactor.GetSavedSearchById
import tachiyomi.anime.domain.source.interactor.GetSavedSearchBySourceId
import tachiyomi.anime.domain.source.interactor.GetSavedSearchBySourceIdFeed
import tachiyomi.anime.domain.source.interactor.GetSavedSearchGlobalFeed
import tachiyomi.anime.domain.source.interactor.GetSourcesWithNonLibraryManga
import tachiyomi.anime.domain.source.interactor.InsertFeedSavedSearch
import tachiyomi.anime.domain.source.interactor.InsertSavedSearch
import tachiyomi.anime.domain.source.interactor.ReorderFeed
import tachiyomi.anime.domain.source.repository.FeedSavedSearchRepository
import tachiyomi.anime.domain.source.repository.SavedSearchRepository
import tachiyomi.anime.domain.source.repository.SourceRepository
import tachiyomi.anime.domain.source.repository.StubSourceRepository
import tachiyomi.anime.domain.track.interactor.DeleteTrack
import tachiyomi.anime.domain.track.interactor.GetTracks
import tachiyomi.anime.domain.track.interactor.GetTracksPerManga
import tachiyomi.anime.domain.track.interactor.InsertTrack
import tachiyomi.anime.domain.track.repository.TrackRepository
import tachiyomi.anime.domain.updates.interactor.GetUpdates
import tachiyomi.anime.domain.updates.repository.UpdatesRepository
import uy.kohesive.injekt.api.InjektModule
import uy.kohesive.injekt.api.InjektRegistrar
import uy.kohesive.injekt.api.addSingletonFactory
import uy.kohesive.injekt.api.get

class AnimeDomainModule : InjektModule {
    override fun InjektRegistrar.registerInjectables() {
        addSingletonFactory<AnimeDatabaseHandler> { AndroidAnimeDatabaseHandler(get(), get<AnimeDatabaseDriver>().driver) }
        addSingletonFactory { AnimeExtensionStoreService(get(), get(), get()) }
        addSingletonFactory<AnimeExtensionStoreRepository> { AnimeExtensionStoreRepositoryImpl(get(), get()) }
        addSingletonFactory<CategoryRepository> { CategoryRepositoryImpl(get()) }
        addSingletonFactory<ChapterRepository> { ChapterRepositoryImpl(get()) }
        addSingletonFactory<CustomButtonRepository> { CustomButtonRepositoryImpl(get()) }
        addSingletonFactory<HistoryRepository> { HistoryRepositoryImpl(get()) }
        addSingletonFactory<LibraryUpdateErrorRepository> { LibraryUpdateErrorRepositoryImpl(get()) }
        addSingletonFactory<LibraryUpdateErrorWithRelationsRepository> { LibraryUpdateErrorWithRelationsRepositoryImpl(get()) }
        addSingletonFactory<LibraryUpdateErrorMessageRepository> { LibraryUpdateErrorMessageRepositoryImpl(get()) }
        addSingletonFactory<CustomMangaRepository> {
            CustomMangaRepositoryImpl(get<Application>()).also { it.warmUp() }
        }
        addSingletonFactory<MangaMergeRepository> { MangaMergeRepositoryImpl(get()) }
        addSingletonFactory<MangaRepository> { MangaRepositoryImpl(get()) }
        addSingletonFactory<FeedSavedSearchRepository> { FeedSavedSearchRepositoryImpl(get()) }
        addSingletonFactory<SavedSearchRepository> { SavedSearchRepositoryImpl(get()) }
        addSingletonFactory<SourceRepository> { SourceRepositoryImpl(get(), get()) }
        addSingletonFactory<StubSourceRepository> { StubSourceRepositoryImpl(get()) }
        addSingletonFactory<TrackRepository> { TrackRepositoryImpl(get()) }
        addSingletonFactory<UpdatesRepository> { UpdatesRepositoryImpl(get()) }

        addSingletonFactory { FilterChaptersForDownload(get(), get(), get(), get()) }

        addSingletonFactory { GetUpcomingManga(get()) }

        addSingletonFactory { AddAnimeExtensionStore(get()) }
        addSingletonFactory { GetAnimeExtensionStoreCountAsFlow(get()) }
        addSingletonFactory { GetAnimeExtensionStores(get()) }
        addSingletonFactory { RemoveAnimeExtensionStore(get()) }
        addSingletonFactory { UpdateAnimeExtensionStores(get()) }

        addSingletonFactory { SetAnimeSeasonFlags(get()) }

        addSingletonFactory { CreateCategoryWithName(get(), get()) }
        addSingletonFactory { DeleteCategory(get(), get(), get()) }
        addSingletonFactory { GetCategories(get()) }
        addSingletonFactory { HideCategory(get()) }
        addSingletonFactory { RenameCategory(get()) }
        addSingletonFactory { ReorderCategory(get()) }
        addSingletonFactory { ResetCategoryFlags(get(), get()) }
        addSingletonFactory { SetDisplayMode(get()) }
        addSingletonFactory { SetMangaCategories(get()) }
        addSingletonFactory { SetSortModeForCategory(get(), get()) }
        addSingletonFactory { UpdateCategory(get()) }

        addSingletonFactory { DeleteChapters(get()) }
        addSingletonFactory { GetChapter(get()) }
        addSingletonFactory { GetChapterByUrl(get()) }
        addSingletonFactory { GetChapterByUrlAndMangaId(get()) }
        addSingletonFactory { GetChaptersByMangaId(get()) }
        addSingletonFactory { GetMergedChaptersByMangaId(get(), get()) }
        addSingletonFactory { SetMangaDefaultChapterFlags(get(), get(), get()) }
        addSingletonFactory { ShouldUpdateDbChapter() }
        addSingletonFactory { UpdateChapter(get()) }

        addSingletonFactory { CreateCustomButton(get()) }
        addSingletonFactory { DeleteCustomButton(get()) }
        addSingletonFactory { GetCustomButtons(get()) }
        addSingletonFactory { ReorderCustomButton(get()) }
        addSingletonFactory { ToggleFavoriteCustomButton(get()) }
        addSingletonFactory { UpdateCustomButton(get()) }

        addSingletonFactory { GetHistory(get()) }
        addSingletonFactory { GetNextChapters(get(), get(), get(), get()) }
        addSingletonFactory { GetTotalReadDuration(get()) }
        addSingletonFactory { RemoveHistory(get()) }
        addSingletonFactory { UpsertHistory(get()) }

        addSingletonFactory { DeleteLibraryUpdateErrors(get()) }
        addSingletonFactory { GetLibraryUpdateErrors(get()) }
        addSingletonFactory { GetLibraryUpdateErrorWithRelations(get()) }
        addSingletonFactory { InsertLibraryUpdateErrors(get()) }

        addSingletonFactory { DeleteLibraryUpdateErrorMessages(get()) }
        addSingletonFactory { GetLibraryUpdateErrorMessages(get()) }
        addSingletonFactory { InsertLibraryUpdateErrorMessages(get()) }

        addSingletonFactory { DeleteByMergeId(get()) }
        addSingletonFactory { DeleteMangaById(get()) }
        addSingletonFactory { DeleteMergeById(get()) }
        addSingletonFactory { FetchInterval(get()) }
        addSingletonFactory { GetAllManga(get()) }
        addSingletonFactory { GetCustomMangaInfo(get()) }
        addSingletonFactory { GetDuplicateLibraryManga(get()) }
        addSingletonFactory { GetFavorites(get()) }
        addSingletonFactory { GetLibraryManga(get()) }
        addSingletonFactory { GetManga(get()) }
        addSingletonFactory { GetMangaBySource(get()) }
        addSingletonFactory { GetMangaByUrlAndSourceId(get()) }
        addSingletonFactory { GetAnimeDownloadOwners(get(), get()) }
        addSingletonFactory { GetMangaWithChaptersAndSeasons(get(), get()) }
        addSingletonFactory { GetMergedManga(get()) }
        addSingletonFactory { GetMergedMangaById(get()) }
        addSingletonFactory { GetMergedMangaForDownloading(get()) }
        addSingletonFactory { GetMergedReferencesById(get()) }
        addSingletonFactory { GetReadMangaNotInLibraryView(get()) }
        addSingletonFactory { InsertMergedReference(get()) }
        addSingletonFactory { NetworkToLocalManga(get()) }
        addSingletonFactory { ResetViewerFlags(get()) }
        addSingletonFactory { SetCustomMangaInfo(get()) }
        addSingletonFactory { SetMangaChapterFlags(get()) }
        addSingletonFactory { UpdateMangaNotes(get()) }
        addSingletonFactory { UpdateMergedSettings(get()) }

        addSingletonFactory { GetAnimeSeasonsByParentId(get()) }
        addSingletonFactory { SetAnimeDefaultSeasonFlags(get(), get(), get()) }
        addSingletonFactory { ShouldUpdateDbSeason() }

        addSingletonFactory { CountFeedSavedSearchBySourceId(get()) }
        addSingletonFactory { CountFeedSavedSearchGlobal(get()) }
        addSingletonFactory { DeleteFeedSavedSearchById(get()) }
        addSingletonFactory { DeleteSavedSearchById(get()) }
        addSingletonFactory { GetFeedSavedSearchBySourceId(get()) }
        addSingletonFactory { GetFeedSavedSearchGlobal(get()) }
        addSingletonFactory { GetRemoteManga(get()) }
        addSingletonFactory { GetSavedSearchById(get()) }
        addSingletonFactory { GetSavedSearchBySourceId(get()) }
        addSingletonFactory { GetSavedSearchBySourceIdFeed(get()) }
        addSingletonFactory { GetSavedSearchGlobalFeed(get()) }
        addSingletonFactory { GetSourcesWithNonLibraryManga(get()) }
        addSingletonFactory { InsertFeedSavedSearch(get()) }
        addSingletonFactory { InsertSavedSearch(get()) }
        addSingletonFactory { ReorderFeed(get()) }

        addSingletonFactory { DeleteTrack(get()) }
        addSingletonFactory { GetTracks(get()) }
        addSingletonFactory { GetTracksPerManga(get()) }
        addSingletonFactory { InsertTrack(get()) }

        addSingletonFactory { GetUpdates(get()) }
        addSingletonFactory { GetAnimeExtensionLanguages(get(), get()) }
        addSingletonFactory { GetAnimeExtensionSources(get()) }
        addSingletonFactory { GetAnimeExtensionsByType(get(), get()) }
        addSingletonFactory { TrustAnimeExtension(get(), get()) }
        addSingletonFactory { RefreshAnimeExtensionStores(get(), get()) }
        addSingletonFactory {
            SyncEpisodesWithSource(
                handler = get(),
                episodes = get(),
                shouldUpdate = get(),
                updateAnime = get(),
                preferences = get(),
                renameDownload = { source, anime, old, new ->
                    get<AnimeDownloadManager>().renameEpisode(source, anime, old, new)
                },
            )
        }
        addSingletonFactory { SyncSeasonsWithSource(get(), get(), get(), get(), get()) }
        addSingletonFactory { UpdateAnime(get(), get()) }
        addSingletonFactory { AnimeTrackSync(get(), get(), get(), get(), get()) }
        addSingletonFactory { SetAnimeSeenStatus(get(), get(), get(), { get() }, { get() }) }
    }
}
