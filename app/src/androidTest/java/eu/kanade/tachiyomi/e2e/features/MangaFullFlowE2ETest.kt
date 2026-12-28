package eu.kanade.tachiyomi.e2e.features

import android.content.Intent
import android.graphics.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.view.descendants
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.tachiyomi.ui.home.HomeScreen
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerConfig
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerViewer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.domain.category.interactor.CreateCategoryWithName
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.interactor.HideCategory
import tachiyomi.domain.category.interactor.SetMangaCategories
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.category.repository.CategoryRepository
import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.chapter.interactor.UpdateChapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.history.interactor.GetHistory
import tachiyomi.domain.library.model.LibraryGroup
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.GetCustomMangaInfo
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.interactor.SetCustomMangaInfo
import tachiyomi.domain.manga.interactor.UpdateMangaNotes
import tachiyomi.domain.manga.model.CustomMangaInfo
import tachiyomi.domain.source.interactor.DeleteFeedSavedSearchById
import tachiyomi.domain.source.interactor.DeleteSavedSearchById
import tachiyomi.domain.source.interactor.InsertFeedSavedSearch
import tachiyomi.domain.source.interactor.InsertSavedSearch
import tachiyomi.domain.source.model.FeedSavedSearch
import tachiyomi.domain.source.model.SavedSearch
import tachiyomi.domain.updates.interactor.GetUpdates
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.source.local.LocalSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

@RunWith(AndroidJUnit4::class)
internal class MangaFullFlowE2ETest : LocalMediaE2ETest() {
    @Before
    fun setUpLocalSource() = useLocalStorage()

    @Test
    fun hiddenCategoriesAndCustomInfoReachLibraryAndDetail() {
        val preferences = Injekt.get<LibraryPreferences>()
        setForTest(preferences.categoryTabs, true)
        setForTest(preferences.groupLibraryBy, LibraryGroup.BY_DEFAULT)
        setForTest(preferences.showHiddenCategories, false)
        val title = "Edited $unique"
        val notes = "Reader note $unique"
        val regular = "Books $unique"
        val hidden = "Private $unique"
        val manga = runBlocking {
            val manga = seedBook().manga
            val shelf = createCategory(regular)
            val privateShelf = createCategory(hidden)
            val categories = Injekt.get<GetCategories>()
            val ids = listOf(shelf.id, privateShelf.id)
            Injekt.get<SetMangaCategories>().await(manga.id, ids)
            assertEquals(ids.toSet(), categories.await(manga.id).map { it.id }.toSet())
            assertEquals(HideCategory.Result.Success, Injekt.get<HideCategory>().await(privateShelf))
            assertTrue(categories.await(manga.id).single { it.id == privateShelf.id }.hidden)

            editTitle(manga.id, title)
            assertTrue(Injekt.get<UpdateMangaNotes>()(manga.id, notes))
            checkNotNull(Injekt.get<GetManga>().await(manga.id))
        }
        assertEquals(title, manga.title)
        assertEquals(notes, manga.notes)
        node(hasText(regular)).performScrollTo().assertIsDisplayed()
        gone(hasText(hidden))
        preferences.showHiddenCategories.set(true)
        node(hasText(hidden)).performScrollTo().assertIsDisplayed().performClick()
        visibleText(title)
        preferences.showHiddenCategories.set(false)
        gone(hasText(hidden))
        openDetail(HomeScreen.Tab.MangaLib(manga.id))
        visibleText(title)
        node(hasText(notes)).performScrollTo().assertIsDisplayed()
    }

    private fun editTitle(id: Long, title: String) {
        val editor = Injekt.get<SetCustomMangaInfo>()
        val original = Injekt.get<GetCustomMangaInfo>().get(id)
        preserveEdits(File(context.getExternalFilesDir(null), "edits.json"))
        onCleanup { editor.set(original ?: CustomMangaInfo(id, null)) }
        editor.set(CustomMangaInfo(id, title = title, author = "Local author"))
    }

    private suspend fun createCategory(name: String): Category {
        val result = Injekt.get<CreateCategoryWithName>().await(name)
        check(result is CreateCategoryWithName.Result.Success)
        val category = Injekt.get<GetCategories>().await().single { it.name == name }
        onCleanup { Injekt.get<CategoryRepository>().delete(category.id) }
        return category
    }

    @Test
    fun savedSearchInMangaFeedBulkFavoritesBothLocalBooks() {
        with(Injekt.get<LibraryPreferences>()) {
            setForTest(defaultCategory, 0)
            setForTest(fetchChaptersOnAdd, false)
            setForTest(fetchMetadataOnAdd, false)
        }
        val feedName = "Manga feed $unique"
        val books = runBlocking {
            val entries = listOf("North", "South").map { seedBook("$it $unique", favorite = false).manga }
            val search = SavedSearch(-1, LocalSource.ID, feedName, query = unique, filtersJson = null)
            val searchId = checkNotNull(Injekt.get<InsertSavedSearch>().await(search))
            onCleanup { Injekt.get<DeleteSavedSearchById>().await(searchId) }
            val feed = FeedSavedSearch(-1, LocalSource.ID, searchId, global = true, feedOrder = 0)
            val feedId = checkNotNull(Injekt.get<InsertFeedSavedSearch>().await(feed))
            onCleanup { Injekt.get<DeleteFeedSavedSearchById>().await(feedId) }
            entries
        }
        select("nav_browse")
        select("browse_manga_feed")
        visibleText(feedName)
        books.forEach { visibleText(it.title) }
        node(hasContentDescription(label(KMR.strings.action_bulk_select))).performClick()
        books.forEach { node(hasText(it.title)).performClick() }
        node(hasContentDescription(label(MR.strings.add_to_library))).performClick()
        val getManga = Injekt.get<GetManga>()
        await("both feed selections in the library") {
            books.all { getManga.await(it.id)?.favorite == true }
        }
        select("nav_library")
        books.forEach { visibleText(it.title) }
        runBlocking {
            val id = books.first().id
            assertTrue(Injekt.get<UpdateManga>().awaitUpdateFavorite(id, false))
            assertFalse(checkNotNull(getManga.await(id)).favorite)
            assertTrue(checkNotNull(getManga.await(books.last().id)).favorite)
        }
    }

    @Test
    fun readerRendersCbzPagesAndPersistsBookmarkProgressUpdatesAndHistory() {
        with(Injekt.get<ReaderPreferences>()) {
            setForTest(defaultReadingMode, ReadingMode.LEFT_TO_RIGHT.flagValue)
            setForTest(pageLayout, PagerConfig.PageLayout.SINGLE_PAGE)
            setForTest(useAutoWebtoon, false)
            setForTest(navigateToPan, false)
            setForTest(pageTransitionsPager, false)
            setForTest(cropBorders, false)
            setForTest(showNavigationOverlayNewUser, false)
            setForTest(showNavigationOverlayOnStart, false)
        }
        val (manga, chapters) = runBlocking { seedBook() }
        val id = chapters.first().id
        val getChapter = Injekt.get<GetChapter>()
        val updates = Injekt.get<GetUpdates>()
        val history = Injekt.get<GetHistory>()
        runBlocking {
            Injekt.get<UpdateChapter>().await(ChapterUpdate(id, bookmark = true))
            val update = updates.await(read = false, after = manga.dateAdded).single { it.chapterId == id }
            assertTrue(update.bookmark)
            assertTrue(history.await(manga.id).isEmpty())
        }

        val intent = ReaderActivity.newIntent(context, manga.id, id)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            for (page in 1..3) {
                if (page > 1) {
                    scenario.onActivity { (it.viewModel.state.value.viewer as PagerViewer).moveToNext() }
                }
                await("decoded CBZ page $page") {
                    var rendered = false
                    scenario.onActivity { reader ->
                        val state = reader.viewModel.state.value
                        val current = state.viewerChapters?.currChapter
                        rendered = current?.chapter?.id == id && current.pages?.size == 3 && state.currentPage == page &&
                            reader.binding.viewerContainer.descendants.filterIsInstance<SubsamplingScaleImageView>().any {
                                it.isReady && it.sWidth == 300 + 20 * page && it.getGlobalVisibleRect(Rect())
                            }
                    }
                    rendered
                }
                await("saved page $page") { getChapter.await(id)?.lastPageRead == page - 1L }
            }
            scenario.onActivity { it.finish() }
            await("reader teardown") { scenario.state == Lifecycle.State.DESTROYED }
        }
        await("reader history") { history.await(manga.id).any { it.chapterId == id && it.readAt != null } }
        runBlocking {
            val saved = checkNotNull(getChapter.await(id))
            assertTrue(saved.read)
            assertTrue(saved.bookmark)
            assertEquals(2L, saved.lastPageRead)
            assertTrue(updates.await(read = true, after = manga.dateAdded).any { it.chapterId == id && it.bookmark })
        }
        select("nav_updates")
        select("updates_manga")
        visibleText(manga.title)
        select("nav_history")
        select("history_manga")
        visibleText(manga.title)
    }
}
