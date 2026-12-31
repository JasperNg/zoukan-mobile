package tachiyomi.anime.data

import app.cash.sqldelight.Query
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import exh.source.MERGED_SOURCE_ID
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import tachiyomi.anime.data.category.CategoryRepositoryImpl
import tachiyomi.anime.data.chapter.ChapterRepositoryImpl
import tachiyomi.anime.data.custombutton.CustomButtonRepositoryImpl
import tachiyomi.anime.data.history.HistoryRepositoryImpl
import tachiyomi.anime.data.libraryUpdateError.LibraryUpdateErrorRepositoryImpl
import tachiyomi.anime.data.libraryUpdateError.LibraryUpdateErrorWithRelationsRepositoryImpl
import tachiyomi.anime.data.libraryUpdateErrorMessage.LibraryUpdateErrorMessageRepositoryImpl
import tachiyomi.anime.data.manga.MangaMergeRepositoryImpl
import tachiyomi.anime.data.manga.MangaRepositoryImpl
import tachiyomi.anime.data.source.FeedSavedSearchRepositoryImpl
import tachiyomi.anime.data.source.SavedSearchRepositoryImpl
import tachiyomi.anime.data.source.StubSourceRepositoryImpl
import tachiyomi.anime.data.track.TrackRepositoryImpl
import tachiyomi.anime.data.updates.UpdatesRepositoryImpl
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.category.model.Category
import tachiyomi.anime.domain.custombuttons.model.CustomButtonUpdate
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.episode.model.EpisodeUpdate
import tachiyomi.anime.domain.history.model.HistoryUpdate
import tachiyomi.anime.domain.libraryUpdateError.model.LibraryUpdateError
import tachiyomi.anime.domain.libraryUpdateErrorMessage.model.LibraryUpdateErrorMessage
import tachiyomi.anime.domain.manga.interactor.GetCustomMangaInfo
import tachiyomi.anime.domain.manga.model.CustomMangaInfo
import tachiyomi.anime.domain.manga.model.MangaUpdate
import tachiyomi.anime.domain.manga.model.MergedMangaReference
import tachiyomi.anime.domain.manga.repository.AnimeDownloadOwner
import tachiyomi.anime.domain.manga.repository.CustomMangaRepository
import tachiyomi.anime.domain.source.model.FeedSavedSearch
import tachiyomi.anime.domain.source.model.SavedSearch
import tachiyomi.anime.domain.track.model.Track
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingletonFactory
import java.util.Date

class AnimeDatabaseTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun registerCustomInfo() {
            Injekt.addSingletonFactory {
                GetCustomMangaInfo(
                    object : CustomMangaRepository {
                        override fun get(mangaId: Long) = null
                        override fun set(mangaInfo: CustomMangaInfo) = Unit
                    },
                )
            }
        }
    }

    @Test
    fun `owner queries batch distinct IDs and retain shared children under every parent`() = runTest {
        withAnimeDatabase { handler ->
            val counted = object : AnimeDatabaseHandler by handler {
                var queries = 0

                override suspend fun <T : Any> awaitList(
                    inTransaction: Boolean,
                    block: suspend AnimeDatabase.() -> Query<T>,
                ): List<T> {
                    queries++
                    return handler.awaitList(inTransaction, block)
                }
            }
            val anime = MangaRepositoryImpl(counted)
            val merges = MangaMergeRepositoryImpl(counted)
            val parents = anime.insertNetworkManga(
                (1..501).map { Anime.create().copy(source = 41, url = "/parent/$it", fetchType = FetchType.Seasons) },
            )
            val children = anime.insertNetworkManga(
                parents.map { parent ->
                    Anime.create().copy(
                        source = 42,
                        url = "/child/${parent.id}",
                        ogTitle = "Season ${parent.id}",
                        parentId = parent.id,
                    )
                },
            )
            val episodes = ChapterRepositoryImpl(handler).addAll(
                children.map { Episode.create().copy(mangaId = it.id, url = "/episode/${it.id}") },
            )
            episodes.size shouldBe parents.size
            val shared = children.first()
            val references = parents.map { parent ->
                MergedMangaReference(
                    id = -1,
                    isInfoManga = true,
                    getChapterUpdates = true,
                    chapterSortMode = MergedMangaReference.CHAPTER_SORT_NONE,
                    chapterPriority = 0,
                    downloadChapters = false,
                    mergeId = parent.id,
                    mergeUrl = parent.url,
                    mangaId = shared.id,
                    mangaUrl = shared.url,
                    mangaSourceId = shared.source,
                )
            }
            val sibling = references.last().copy(mangaId = children.last().id, mangaUrl = children.last().url)
            merges.insertAll(references + references.first() + references.last().copy(mangaId = null) + sibling)

            anime.getSeasonDownloadOwnersByParentIds(emptyList()) shouldBe emptyMap()
            merges.getMergedDownloadOwnersByMergeIds(emptyList()) shouldBe emptyMap()
            anime.getEpisodeDownloadOwnersByEpisodeIds(emptyList()) shouldBe emptyMap()
            counted.queries shouldBe 0

            val parentIds = parents.map { it.id }
            val episodeIds = episodes.map { it.id }
            val owners = children.map { AnimeDownloadOwner(it.id, it.source, it.ogTitle) }
            anime.getSeasonDownloadOwnersByParentIds(parentIds + parentIds + -1L) shouldBe
                parentIds.zip(owners.map { listOf(it) }).toMap()
            counted.queries shouldBe 2
            val merged = merges.getMergedDownloadOwnersByMergeIds(parentIds + parentIds + -1L)
            merged.mapValues { (_, entries) -> entries.sortedBy { it.id } } shouldBe
                parentIds.associateWith { id ->
                    if (id == parentIds.last()) listOf(owners.first(), owners.last()) else listOf(owners.first())
                }
            counted.queries shouldBe 4
            anime.getEpisodeDownloadOwnersByEpisodeIds(episodeIds + episodeIds + -1L) shouldBe
                episodeIds.zip(owners).toMap()
            counted.queries shouldBe 6
        }
    }

    @Test
    fun `season and episode statistics reach the library and retain anime fields`() = runTest {
        withAnimeDatabase { handler ->
            val anime = MangaRepositoryImpl(handler)
            val episodes = ChapterRepositoryImpl(handler)
            val categories = CategoryRepositoryImpl(handler)
            val series = Anime.create().copy(
                source = 41,
                url = "/series",
                ogTitle = "Series",
                ogGenre = listOf("Action", "Drama"),
                favorite = true,
                fetchType = FetchType.Seasons,
                updateStrategy = UpdateStrategy.ONLY_FETCH_ONCE,
                backgroundUrl = "https://example.com/bg.jpg",
                initialized = true,
            )
            val parent = anime.insertNetworkManga(listOf(series)).single()
            val season = anime.insertNetworkManga(
                listOf(
                    Anime.create().copy(
                        source = series.source,
                        url = "/series/1",
                        ogTitle = "Season 1",
                        parentId = parent.id,
                        seasonNumber = 1.0,
                    ),
                ),
            ).single()
            anime.getChildrenByParentIds(listOf(parent.id)) shouldBe listOf(season)
            val category = categories.insert(Category(-1, "Watching", 1, 0, false))
            anime.setMangaCategories(parent.id, listOf(category))
            categories.getCategoriesByMangaId(parent.id).single().name shouldBe "Watching"

            val first = Episode.create().copy(
                mangaId = season.id,
                url = "/1",
                name = "Pilot",
                chapterNumber = 1.0,
                bookmark = true,
                fillermark = true,
                read = true,
                summary = "Summary",
                previewUrl = "https://example.com/1.jpg",
                dateUpload = 1000,
            )
            val inserted = episodes.addAll(
                listOf(first, first.copy(url = "/2", chapterNumber = 2.0, read = false, bookmark = false, fillermark = false)),
            )
            episodes.getChapterById(inserted.first().id) shouldBe inserted.first()
            anime.getAnimeSeasonsByIdAsFlow(parent.id).first().single().apply {
                this.anime.seasonNumber shouldBe 1.0
                totalCount shouldBe 2L
                seenCount shouldBe 1L
                bookmarkSeenCount shouldBe 1L
                fillermarkCount shouldBe 1L
            }
            anime.getLibraryManga().single().apply {
                manga.genre shouldBe series.genre
                manga.fetchType shouldBe FetchType.Seasons
                manga.updateStrategy shouldBe UpdateStrategy.ONLY_FETCH_ONCE
                manga.backgroundUrl shouldBe series.backgroundUrl
                this.categories shouldBe listOf(category)
                totalChapters shouldBe 1L
                unreadCount shouldBe 1L
            }
            episodes.update(EpisodeUpdate(inserted.last().id, read = true))
            anime.getLibraryManga().single().unreadCount shouldBe 0L
            anime.removeParentIdByIds(listOf(season.id))
            anime.getAnimeSeasonsById(parent.id) shouldBe emptyList()
            anime.getDeletableParentAnime().first().single().animeId shouldBe season.id
        }
    }

    @Test
    fun `watch history and updates follow progress and cascade on removal`() = runTest {
        withAnimeDatabase { handler ->
            val anime = MangaRepositoryImpl(handler)
            val episodes = ChapterRepositoryImpl(handler)
            val history = HistoryRepositoryImpl(handler)
            val updates = UpdatesRepositoryImpl(handler)
            val entry = anime.insertNetworkManga(
                listOf(Anime.create().copy(ogTitle = "Series", url = "/series", favorite = true)),
            ).single()
            val episode = episodes.addAll(
                listOf(
                    Episode.create().copy(
                        mangaId = entry.id,
                        dateFetch = 3000,
                        dateUpload = 2000,
                        lastPageRead = 42,
                        totalPages = 1200,
                    ),
                ),
            ).single()
            history.upsertHistory(HistoryUpdate(episode.id, Date(4000), 30))
            history.upsertHistory(HistoryUpdate(episode.id, Date(5000), 12))
            history.getTotalReadDuration() shouldBe 42L
            history.getHistoryByMangaId(entry.id).single().readAt shouldBe Date(5000)
            history.getLastHistory()?.lastPageRead shouldBe 42L
            history.getHistory("series", true, true, false).first().single().chapterId shouldBe episode.id
            updates.awaitWithRead(false, 0, 10).single().episodeId shouldBe episode.id
            episodes.update(EpisodeUpdate(episode.id, read = true))
            updates.awaitWithRead(false, 0, 10) shouldBe emptyList()
            anime.deleteManga(entry.id)
            episodes.getChapterById(episode.id) shouldBe null
            history.getTotalReadDuration() shouldBe 0L
        }
    }

    @Test
    fun `nested writes roll back together and release the transaction dispatcher`() = runTest {
        withAnimeDatabase { handler ->
            val repo = MangaRepositoryImpl(handler)
            val failure = runCatching {
                handler.await(inTransaction = true) {
                    val inserted = repo.insertNetworkManga(listOf(Anime.create().copy(url = "/rollback"))).single()
                    repo.update(MangaUpdate(inserted.id, notes = "Temporary"))
                    error("rollback")
                }
            }.exceptionOrNull()
            failure?.message shouldBe "rollback"
            repo.getAll() shouldBe emptyList()
            repo.insertNetworkManga(listOf(Anime.create().copy(url = "/success"))).single().url shouldBe "/success"
        }
    }

    @Test
    fun `source feeds and saved searches deduplicate and cascade`() = runTest {
        withAnimeDatabase { handler ->
            val sources = StubSourceRepositoryImpl(handler)
            val searches = SavedSearchRepositoryImpl(handler)
            val feeds = FeedSavedSearchRepositoryImpl(handler)
            sources.upsertStubSource(123, "en", "Old name")
            sources.upsertStubSource(123, "en", "Example")
            sources.subscribeAll().first().single().name shouldBe "Example"
            val search = SavedSearch(-1, 123, "Watching", "series", "[]")
            val id = searches.insert(search)
            searches.insert(search) shouldBe id
            val feed = FeedSavedSearch(-1, search.source, id, global = false, feedOrder = 0)
            val feedId = feeds.insert(feed)
            feeds.insert(feed) shouldBe feedId
            feeds.insert(feed.copy(global = true))
            feeds.getGlobalFeedSavedSearch().single() shouldBe search.copy(id = id)
            feeds.countBySourceId(123) shouldBe 1L
            searches.delete(id)
            feeds.countGlobal() shouldBe 0L
            feeds.getBySourceId(123) shouldBe emptyList()
        }
    }

    @Test
    fun `merged anime keep their download references and filter excluded episode groups`() = runTest {
        withAnimeDatabase { handler ->
            val anime = MangaRepositoryImpl(handler)
            val merges = MangaMergeRepositoryImpl(handler)
            val episodes = ChapterRepositoryImpl(handler)
            val (merged, child) = anime.insertNetworkManga(
                listOf(
                    Anime.create().copy(source = MERGED_SOURCE_ID, url = "/merged", favorite = true),
                    Anime.create().copy(source = 11, url = "/child"),
                ),
            )
            val id = merges.insert(
                MergedMangaReference(
                    id = -1,
                    isInfoManga = true,
                    getChapterUpdates = true,
                    chapterSortMode = MergedMangaReference.CHAPTER_SORT_NONE,
                    chapterPriority = 0,
                    downloadChapters = true,
                    mergeId = merged.id,
                    mergeUrl = merged.url,
                    mangaId = child.id,
                    mangaUrl = child.url,
                    mangaSourceId = child.source,
                ),
            )
            merges.getReferencesById(merged.id).single().id shouldBe id
            merges.getMergeMangaForDownloading(merged.id).single().id shouldBe child.id
            val episode = Episode.create().copy(mangaId = child.id, url = "/1", scanlator = "Group")
            episodes.addAll(listOf(episode))
            anime.getLibraryManga().single().totalChapters shouldBe 1L
            handler.await { excluded_scanlatorsQueries.insert(merged.id, "Group") }
            episodes.getMergedChapterByMangaId(merged.id, applyFilter = false).size shouldBe 1
            episodes.getMergedChapterByMangaId(merged.id, applyFilter = true) shouldBe emptyList()
            anime.deleteManga(merged.id)
            merges.getReferencesById(merged.id) shouldBe emptyList()
        }
    }

    @Test
    fun `tracking and update errors reference the anime library entry`() = runTest {
        withAnimeDatabase { handler ->
            val anime = MangaRepositoryImpl(handler)
            val tracks = TrackRepositoryImpl(handler)
            val errors = LibraryUpdateErrorRepositoryImpl(handler)
            val messages = LibraryUpdateErrorMessageRepositoryImpl(handler)
            val relations = LibraryUpdateErrorWithRelationsRepositoryImpl(handler)
            val entry = anime.insertNetworkManga(
                listOf(Anime.create().copy(url = "/series", favorite = true, ogTitle = "Series")),
            ).single()
            val track = Track(-1, entry.id, 3, 7, 42, "Series", 3.5, 12, 1, 8.0, "/tracker/7", 0, 0, true)
            tracks.insert(track)
            val saved = tracks.getTracksByMangaId(entry.id).single()
            saved shouldBe track.copy(id = saved.id)
            saved.lastEpisodeSeen shouldBe 3.5

            val message = LibraryUpdateErrorMessage(-1, "Source unavailable")
            val messageId = messages.insert(message)
            messages.insert(message) shouldBe messageId
            errors.upsert(LibraryUpdateError(-1, entry.id, messageId))
            relations.subscribeAll().first().single().mangaTitle shouldBe entry.title
            anime.deleteManga(entry.id)
            tracks.getTracks() shouldBe emptyList()
            errors.cleanUnrelevantMangaErrors()
            errors.getAll() shouldBe emptyList()
        }
    }

    @Test
    fun `default skip intro button and user buttons survive partial updates`() = runTest {
        withAnimeDatabase { handler ->
            val buttons = CustomButtonRepositoryImpl(handler)
            val intro = buttons.getAll().single()
            intro.isFavorite shouldBe true
            intro.getButtonOnStartup(intro.id).contains("if true then") shouldBe true
            buttons.insertCustomButton("Seek", 1, "seek", "long", "startup")
            val seek = buttons.subscribeAll().first().last()
            buttons.updatePartialCustomButton(CustomButtonUpdate(id = seek.id, isFavorite = true))
            buttons.getAll().last() shouldBe seek.copy(isFavorite = true)
            buttons.deleteCustomButton(seek.id)
            buttons.getAll() shouldBe listOf(intro)
        }
    }
}
