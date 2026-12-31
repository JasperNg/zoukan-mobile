package eu.kanade.tachiyomi.anime.ui.core

import androidx.compose.runtime.DisallowComposableCalls
import cafe.adriel.voyager.core.annotation.InternalVoyagerApi
import cafe.adriel.voyager.core.model.ScreenModel
import cafe.adriel.voyager.core.model.ScreenModelStore
import cafe.adriel.voyager.core.screen.Screen
import eu.kanade.domain.anime.interactor.AnimeDownloadOwner
import eu.kanade.domain.anime.interactor.GetAnimeDownloadOwners
import eu.kanade.domain.anime.track.AnimeTrackSync
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadManager
import eu.kanade.tachiyomi.anime.data.download.model.AnimeDownload
import eu.kanade.tachiyomi.anime.data.track.AnimeTrackApi
import eu.kanade.tachiyomi.anime.preferences.AnimeLibraryPreferences
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.anime.ui.detail.AnimeDetailData
import eu.kanade.tachiyomi.anime.ui.detail.AnimeDetailSource
import eu.kanade.tachiyomi.anime.ui.detail.AnimeEvent
import eu.kanade.tachiyomi.anime.ui.detail.AnimeMatch
import eu.kanade.tachiyomi.anime.ui.detail.AnimeScreenModel
import eu.kanade.tachiyomi.anime.ui.detail.AnimeTrackerCatalogue
import eu.kanade.tachiyomi.anime.ui.detail.AnimeTrackingScreenModel
import eu.kanade.tachiyomi.anime.ui.detail.EpisodeActions
import eu.kanade.tachiyomi.anime.ui.detail.EpisodeFilter
import eu.kanade.tachiyomi.anime.ui.detail.RemoteProgress
import eu.kanade.tachiyomi.anime.ui.detail.linkedTrack
import eu.kanade.tachiyomi.anime.ui.history.AnimeHistoryScreenModel
import eu.kanade.tachiyomi.anime.ui.library.AnimeLibraryFilter
import eu.kanade.tachiyomi.anime.ui.library.AnimeLibraryScreenModel
import eu.kanade.tachiyomi.anime.ui.updates.AnimeUpdatesScreenModel
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.data.download.index.DownloadIndexCoordinator
import eu.kanade.tachiyomi.data.download.index.DownloadIndexState
import eu.kanade.tachiyomi.data.download.index.DownloadMedia
import eu.kanade.tachiyomi.data.download.index.IndexReadiness
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import exh.source.MERGED_SOURCE_ID
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.anime.interactor.GetAnime
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.category.interactor.GetCategories
import tachiyomi.anime.domain.category.model.Category
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.history.interactor.GetHistory
import tachiyomi.anime.domain.history.interactor.GetNextChapters
import tachiyomi.anime.domain.history.model.HistoryWithRelations
import tachiyomi.anime.domain.library.model.LibraryDisplayMode
import tachiyomi.anime.domain.library.model.LibraryManga
import tachiyomi.anime.domain.library.model.LibrarySort
import tachiyomi.anime.domain.manga.interactor.GetLibraryManga
import tachiyomi.anime.domain.manga.interactor.SetMangaChapterFlags
import tachiyomi.anime.domain.manga.model.AnimeUpdate
import tachiyomi.anime.domain.manga.repository.MangaRepository
import tachiyomi.anime.domain.source.model.StubSource
import tachiyomi.anime.domain.track.interactor.GetTracks
import tachiyomi.anime.domain.track.interactor.GetTracksPerManga
import tachiyomi.anime.domain.track.repository.TrackRepository
import tachiyomi.anime.domain.updates.interactor.GetUpdates
import tachiyomi.anime.domain.updates.model.UpdatesWithRelations
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.TriState
import java.io.IOException
import java.util.Date
import kotlin.time.Duration.Companion.seconds

/**
 * Exercise the same Voyager store and flows used on device. Always dispose collectors, even if an
 * assertion fails, so each test owns its model and does not share a coroutine scope with the next.
 */
class AnimeModelFlowsTest {
    @OptIn(InternalVoyagerApi::class)
    private inline fun <reified T : ScreenModel> withModel(
        crossinline create: @DisallowComposableCalls () -> T,
        crossinline test: suspend (T) -> Unit,
    ) = runBlocking {
        val holder = "AnimeModelFlowsTest-${T::class.simpleName}"
        val model = ScreenModelStore.getOrPut(holder, null) { create() }
        try {
            withTimeout(10.seconds) { test(model) }
        } finally {
            ScreenModelStore.onDispose(mockk<Screen> { every { key } returns holder })
        }
    }

    private inline fun <reified T : Any> preference(default: T): Preference<T> {
        val values = MutableStateFlow(default)
        return mockk {
            every { get() } answers { values.value }
            every { set(any()) } answers { values.value = firstArg() }
            every { changes() } returns values
        }
    }

    @Test
    fun `history distinguishes failed observation from empty history after retry`() {
        val history = mockk<GetHistory> {
            every { subscribe("", null, null, null) } returns flow { throw IOException("offline") } andThen flowOf(emptyList())
        }
        withModel({ AnimeHistoryScreenModel(history, mockk(), mockk()) }) { model ->
            model.state.first { !it.loading }.loadError shouldBe "offline"
            model.search("title")
            model.retry()
            val ready = model.state.first { !it.loading && it.loadError == null }
            ready.query shouldBe "title"
            ready.hasHistory shouldBe false
        }
    }

    @Test
    fun `updates retry rebuilds a flow that failed during creation`() {
        val updates = mockk<GetUpdates> {
            every { subscribe(any(), null, null, null, false) } throws IOException("offline") andThen flowOf(emptyList())
        }
        val actions = mockk<EpisodeActions> { every { queue } returns flowOf(emptyMap()) }
        withModel({ AnimeUpdatesScreenModel(updates, actions, mockk(), coordinator, mockk()) }) { model ->
            model.state.first { !it.loading }.loadError shouldBe "offline"
            model.retry()
            model.state.first { !it.loading && it.loadError == null }.days.isEmpty() shouldBe true
        }
    }

    private val index = MutableStateFlow(DownloadIndexState("root", 1))
    private val coordinator = mockk<DownloadIndexCoordinator> {
        every { state(DownloadMedia.ANIME) } returns index
    }

    private val anime = Anime.create().copy(
        id = 7,
        source = 20,
        initialized = true,
        ogTitle = "Horizon",
        chapterFlags = Anime.EPISODE_SORTING_NUMBER or Anime.EPISODE_SORT_ASC,
    )
    private val categories = listOf(Category(1, "Visible", 1, 0, false), Category(2, "Private", 2, 0, true))
    private val getCategories = mockk<GetCategories> {
        every { subscribe() } returns flowOf(categories)
        every { subscribe(7) } returns flowOf(categories)
    }
    // The flow property and the snapshot method share the JVM name getCatalogueSources.
    // Keep a real getter here so a mocking framework cannot mix their return types.
    private val sources = object : AnimeSourceManager by mockk<AnimeSourceManager>() {
        override val isInitialized = MutableStateFlow(false)
        override val catalogueSources = flowOf(emptyList<AnimeCatalogueSource>())

        override fun getOrStub(sourceKey: Long) = StubSource(sourceKey, "en", "Source")

        override fun get(sourceKey: Long): AnimeSource? = null
    }
    private val base = mockk<BasePreferences> { every { downloadedOnly } returns preference(false) }

    @Test
    fun `library reacts to visibility search and filter changes while dropping hidden selections`() {
        val pref = mockk<AnimeLibraryPreferences> {
            every { showHiddenCategories() } returns preference(false)
            every { displayMode() } returns preference(LibraryDisplayMode.List)
            every { sortingMode() } returns preference(LibrarySort.default)
            every { categorizedDisplaySettings() } returns preference(false)
            every { showEmptyCategoriesSearch() } returns preference(false)
            every { sortTagsForLibrary() } returns preference(emptySet())
            every { randomSortSeed() } returns preference(0)
            every { downloadBadge() } returns preference(false)
            every { lastUsedCategory() } returns preference(0)
        }
        AnimeLibraryFilter.entries.forEach { filter ->
            every { filter.preference(pref) } returns preference(TriState.DISABLED)
        }
        val row = LibraryManga(anime, listOf(1), 12, 3, 0, 0, 0, 0, 0, 0, 0)
        val other = row.copy(manga = anime.copy(id = 8, ogTitle = "Forest"), categories = listOf(2))
        val library = mockk<GetLibraryManga> {
            every { subscribe() } throws IOException("offline") andThen flowOf(listOf(row, other))
        }
        val tracks = mockk<GetTracksPerManga>()
        val owners = mockk<GetAnimeDownloadOwners>()
        val downloads = mockk<AnimeDownloadManager> { every { queueState } returns MutableStateFlow(emptyList()) }
        withModel({
            AnimeLibraryScreenModel(
                getLibrary = library,
                getTracks = tracks,
                categories = getCategories,
                setCategories = mockk(),
                sortMode = mockk(),
                sources = sources,
                downloads = downloads,
                getAnime = mockk(),
                getEpisodes = mockk(),
                getSeasons = mockk(),
                getMerged = mockk(),
                getMergedEpisodes = mockk(),
                nextEpisodes = mockk(),
                seenStatus = mockk(),
                updateAnime = mockk(),
                base = base,
                preferences = pref,
                coordinator = coordinator,
                owners = owners,
            )
        }) { model ->
            model.state.first { !it.loading }.loadError shouldBe "offline"
            model.retry()
            model.state.first { !it.loading && it.loadError == null }.pages.single().items.single().id shouldBe 7L
            pref.showHiddenCategories().set(true)
            model.state.first { it.pages.size == 2 }
            model.toggle(8)
            model.state.value.selected.single().id shouldBe 8L
            pref.showHiddenCategories().set(false)
            model.state.first { it.pages.size == 1 }.selection.isEmpty() shouldBe true
            model.search("forest")
            model.state.first { it.pages.isEmpty() }
            model.search(null)
            model.state.first { it.pages.isNotEmpty() }
            model.setFilter(AnimeLibraryFilter.Started, TriState.ENABLED_NOT)
            model.state.first { it.pages.isEmpty() }.options.filtered shouldBe true
            model.clearFilters()
            model.state.first { it.pages.isNotEmpty() }.options.filtered shouldBe false
            verify(exactly = 0) {
                tracks.subscribe()
                downloads.queueState
                downloads.getDownloadCount(any())
                coordinator.state(any())
            }
            pref.downloadBadge().set(true)
            model.state.first { !it.loading && it.pages.isNotEmpty() }.pages.single().items.single().downloads shouldBe 0
            base.downloadedOnly.set(true)
            val pending = model.state.first { it.options.downloadedOnly }
            pending.loading shouldBe true
            pending.pages shouldBe emptyList()
            model.setFilter(AnimeLibraryFilter.Downloaded, TriState.ENABLED_NOT)
            base.downloadedOnly.set(false)
            model.state.first { !it.options.downloadedOnly && it.options.requiresDownloads }.pages shouldBe emptyList()
            every { downloads.getDownloadCount(any()) } answers { if (firstArg<Anime>().id == 7L) 1 else 0 }
            index.value = index.value.copy(readiness = IndexReadiness.READY, revision = 1)
            model.state.first { !it.loading }.pages shouldBe emptyList()
            base.downloadedOnly.set(true)
            model.state.first { it.options.downloadedOnly && !it.loading }.pages.single().items.single().id shouldBe 7L
            verify(exactly = 2) { downloads.getDownloadCount(any()) }
            coVerify(exactly = 0) {
                owners.awaitForMergedParents(any())
                owners.awaitForSeasonParents(any())
            }
        }
    }

    @Test
    fun `detail observes persisted flags and categories without fetching an initialized list again`() {
        val ep1 = Episode.create().copy(mangaId = 7, id = 1, chapterNumber = 1.0)
        val ep2 = ep1.copy(id = 2, chapterNumber = 2.0)
        val data = MutableStateFlow(AnimeDetailData(anime, listOf(ep2, ep1), emptyList()))
        val source = mockk<AnimeDetailSource>()
        every { source.sources } returns sources
        every { source.url(any()) } returns null
        val rows = MutableSharedFlow<AnimeDetailData>(replay = 1)
        coEvery { source.observe(anime, any()) } returns rows
        val actions = mockk<EpisodeActions> {
            every { queue } returns flowOf(emptyMap())
            every { isDownloaded(any(), any()) } returns false
            coEvery { toggleSeen(1) } returns Unit
        }
        val repository = mockk<MangaRepository> {
            coEvery { getMangaByIdAsFlow(7) } returns flowOf(anime)
            coEvery { getMangaById(7) } answers { data.value.anime }
            coEvery { update(any()) } answers {
                val flags = requireNotNull(firstArg<AnimeUpdate>().chapterFlags)
                data.value = data.value.copy(anime = anime.copy(chapterFlags = flags))
                rows.tryEmit(data.value)
                true
            }
        }
        val tracks = mockk<GetTracks> { every { subscribe(7L) } returns flowOf(emptyList()) }
        val prefs = mockk<AnimeLibraryPreferences> {
            every { showHiddenCategories() } returns preference(false)
            every { defaultCategory() } returns preference(-1)
        }
        withModel({
            AnimeScreenModel(
                animeId = 7,
                source = source,
                getAnime = GetAnime(repository),
                getCategories = getCategories,
                setCategories = mockk(),
                getTracks = tracks,
                updateAnime = mockk(),
                updateEpisode = mockk(),
                updateMerged = mockk(),
                episodeFlags = SetMangaChapterFlags(repository),
                defaultEpisodes = mockk(),
                defaultSeasons = mockk(),
                preferences = prefs,
                coordinator = coordinator,
                base = base,
                actions = actions,
                edits = mockk(),
                networkToLocal = mockk(),
            )
        }) { model ->
            val header = model.state.first { !it.loading && it.details != null }
            header.details?.anime shouldBe anime
            header.details?.listPending shouldBe true
            coVerify(exactly = 0) { repository.getMangaById(any()) }
            coVerify(exactly = 1) { repository.getMangaByIdAsFlow(7) }
            rows.emit(data.value)
            val ready = model.state.first { it.details?.listPending == false && it.memberships.isNotEmpty() }
            ready.categories shouldBe categories.take(1)
            ready.memberships shouldBe listOf(1L, 2L)
            model.defaultCategoryChanges() shouldBe null
            prefs.defaultCategory().set(1)
            model.defaultCategoryChanges() shouldBe mapOf(1L to true)
            prefs.defaultCategory().set(0)
            model.defaultCategoryChanges() shouldBe mapOf(1L to false)
            ready.details?.episodes shouldBe listOf(ep1, ep2)
            verify(exactly = 0) { actions.isDownloaded(any(), any()) }
            base.downloadedOnly.set(true)
            val pending = model.state.first { it.details?.downloadedOnly == true }
            pending.details?.episodes shouldBe emptyList()
            pending.details?.next shouldBe null
            pending.details?.listPending shouldBe true
            every { actions.isDownloaded(anime, ep1) } returns true
            index.value = index.value.copy(readiness = IndexReadiness.READY, revision = 1)
            model.state.first { it.details?.listPending == false }.details?.episodes shouldBe listOf(ep1)
            base.downloadedOnly.set(false)
            model.state.first { it.details?.downloadedOnly == false }
            model.display(Anime.EPISODE_DISPLAY_NUMBER).join()
            model.filter(EpisodeFilter.Unseen, TriState.ENABLED_IS).join()
            model.sort(Anime.EPISODE_SORTING_NUMBER).join()
            val reversed = model.state.first { it.details?.episodes?.firstOrNull()?.id == 2L }
            reversed.details?.anime?.displayMode shouldBe Anime.EPISODE_DISPLAY_NUMBER
            reversed.details?.anime?.unreadFilter shouldBe TriState.ENABLED_IS
            model.sort(Anime.EPISODE_SORTING_UPLOAD_DATE).join()
            data.value.anime.sortDescending() shouldBe false
            data.value.anime.sorting shouldBe Anime.EPISODE_SORTING_UPLOAD_DATE
            coVerify(exactly = 0) { source.refresh(any(), any()) }
            model.toggleSeen(1).join()
            coVerify(exactly = 1) { actions.toggleSeen(1) }
        }
    }

    @Test
    fun `manual sync skips unreachable accounts and never rewinds newer progress from another device`() {
        val services = (1L..3L).map { service ->
            mockk<BaseTracker> {
                every { id } returns service
                every { name } returns "Account $service"
                every { getReadingStatus() } returns 1L
            }
        }
        val manager = mockk<TrackerManager> {
            every { loggedInTrackersFlow() } returns flowOf(services)
        }
        every { manager.get(any()) } answers { services.single { it.id == firstArg<Long>() } }
        val linked = services.map { tracker ->
            linkedTrack(7, tracker, AnimeMatch(tracker.id, "Horizon", 12, "/anime/7", null), null, null)
        }
        val tracks = mockk<TrackRepository>(relaxUnitFun = true) {
            coEvery { getTracksByMangaId(7) } returns linked
        }
        val sync = mockk<AnimeTrackSync> { every { isLoggedIn(any()) } returns true }
        val api = mockk<AnimeTrackApi>(relaxUnitFun = true)
        val catalogue = mockk<AnimeTrackerCatalogue> {
            coEvery { progress(1) } throws IOException("offline")
            coEvery { progress(2) } returns RemoteProgress(2)
            coEvery { progress(3) } returns RemoteProgress(8)
        }
        withModel({
            AnimeTrackingScreenModel(7, manager, tracks, sync, api, mockk(), mockk()) { catalogue }
        }) { model ->
            model.syncNow(5.0)
            val result = model.state.first { !it.busy }
            result.synced shouldBe false
            result.syncErrors shouldBe mapOf("Account 1" to "offline")
            coVerify(exactly = 0) { sync.trackEpisode(7, any(), any()) }
            coVerify(exactly = 1) { api.update(any(), any(), any(), any()) }
            coVerify { api.update(linked[1].copy(lastChapterRead = 5.0), services[1], false, 2) }
            coVerify { tracks.insertAll(listOf(linked[1].copy(lastChapterRead = 2.0), linked[2].copy(lastChapterRead = 8.0))) }
        }
    }

    @Test
    fun `updates render before restoration and queue or resume changes preserve groups without rechecking downloads`() {
        val now = System.currentTimeMillis()
        val entry = mockk<UpdatesWithRelations> {
            every { animeId } returns 7L
            every { episodeId } returns 11L
            every { sourceId } returns MERGED_SOURCE_ID
            every { dateFetch } returns now
            every { ogMangaTitle } returns "Horizon"
            every { chapterName } returns "Beginning"
            every { scanlator } returns null
            every { read } returns false
        }
        val downloadQueue = MutableStateFlow(emptyMap<Long, AnimeDownload>())
        val getUpdates = mockk<GetUpdates> {
            every { subscribe(any(), null, null, null, false) } returns flowOf(listOf(entry))
        }
        val actions = mockk<EpisodeActions> {
            every { queue } returns downloadQueue
            every { isDownloaded("Owner", 20, "Beginning", null) } returns true
        }
        val owners = mockk<GetAnimeDownloadOwners> {
            coEvery { awaitForEpisodes(setOf(11L)) } returns mapOf(11L to AnimeDownloadOwner(8, 20, "Owner"))
        }
        val prefs = mockk<AnimeLibraryPreferences> { every { newUpdatesCount() } returns preference(1) }
        withModel({ AnimeUpdatesScreenModel(getUpdates, actions, owners, coordinator, prefs) }) { model ->
            val group = model.state.first { !it.loading }.days.values.single().single()
            model.toggleGroup(group.key)
            verify(exactly = 0) { actions.isDownloaded(any(), any(), any(), any()) }
            index.value = index.value.copy(readiness = IndexReadiness.READY, revision = 1)
            model.state.first { it.downloaded.isNotEmpty() }.expanded shouldBe setOf(group.key)
            model.shown()
            model.shown()
            downloadQueue.value = mapOf(entry.episodeId to mockk())
            model.state.first { it.queue.isNotEmpty() }.expanded shouldBe setOf(group.key)
            verify(exactly = 1) { actions.isDownloaded("Owner", 20, "Beginning", null) }
            coVerify(exactly = 1) { owners.awaitForEpisodes(any()) }
            model.toggleGroup(group.key)
            model.state.value.expanded.isEmpty() shouldBe true
        }
    }

    @Test
    fun `history search honors both custom and original titles and emits playback for a partial episode`() {
        val item = mockk<HistoryWithRelations> {
            every { title } returns "Custom"
            every { ogTitle } returns "Horizon"
            every { readAt } returns Date(1_000)
            every { mangaId } returns 7
            every { chapterId } returns 11
            every { read } returns false
        }
        val getHistory = mockk<GetHistory> {
            every { subscribe("", null, null, null) } returns flowOf(listOf(item))
        }
        withModel({ AnimeHistoryScreenModel(getHistory, mockk<GetNextChapters>(), mockk()) }) { model ->
            model.state.first { !it.loading }.hasHistory shouldBe true
            for (query in listOf("CUSTOM", "horizon")) {
                model.search("other")
                model.state.first { it.days.isEmpty() }
                model.search(query)
                model.state.first { it.days.isNotEmpty() }.days.values.single().single() shouldBe item
            }
            model.resume(item)
            model.events.first() shouldBe AnimeEvent.Play(7, 11)
        }
    }
}
