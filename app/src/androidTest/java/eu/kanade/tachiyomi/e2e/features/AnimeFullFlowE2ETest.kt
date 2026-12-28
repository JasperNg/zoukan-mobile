package eu.kanade.tachiyomi.e2e.features

import android.content.Intent
import android.view.ViewGroup
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.view.descendants
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.tachiyomi.anime.preferences.AnimeLibraryPreferences
import eu.kanade.tachiyomi.anime.ui.stats.AnimeStatsScreenModel
import eu.kanade.tachiyomi.ui.player.AniyomiMPVView
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.ui.player.PlayerOrientation
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.anime.domain.category.interactor.CreateCategoryWithName
import tachiyomi.anime.domain.category.interactor.GetCategories
import tachiyomi.anime.domain.category.interactor.HideCategory
import tachiyomi.anime.domain.category.interactor.SetMangaCategories
import tachiyomi.anime.domain.category.model.Category
import tachiyomi.anime.domain.category.repository.CategoryRepository
import tachiyomi.anime.domain.custombuttons.interactor.CreateCustomButton
import tachiyomi.anime.domain.custombuttons.interactor.DeleteCustomButton
import tachiyomi.anime.domain.custombuttons.interactor.GetCustomButtons
import tachiyomi.anime.domain.custombuttons.interactor.ReorderCustomButton
import tachiyomi.anime.domain.custombuttons.interactor.ToggleFavoriteCustomButton
import tachiyomi.anime.domain.custombuttons.model.CustomButton
import tachiyomi.anime.domain.custombuttons.model.CustomButtonUpdate
import tachiyomi.anime.domain.custombuttons.repository.CustomButtonRepository
import tachiyomi.anime.domain.episode.interactor.GetEpisode
import tachiyomi.anime.domain.history.interactor.GetHistory
import tachiyomi.anime.domain.history.interactor.GetTotalReadDuration
import tachiyomi.anime.domain.manga.interactor.GetCustomMangaInfo
import tachiyomi.anime.domain.manga.interactor.GetLibraryManga
import tachiyomi.anime.domain.manga.interactor.SetCustomMangaInfo
import tachiyomi.anime.domain.manga.interactor.UpdateMangaNotes
import tachiyomi.anime.domain.manga.model.CustomMangaInfo
import tachiyomi.anime.domain.source.interactor.DeleteFeedSavedSearchById
import tachiyomi.anime.domain.source.interactor.DeleteSavedSearchById
import tachiyomi.anime.domain.source.interactor.InsertFeedSavedSearch
import tachiyomi.anime.domain.source.interactor.InsertSavedSearch
import tachiyomi.anime.domain.source.model.FeedSavedSearch
import tachiyomi.anime.domain.source.model.SavedSearch
import tachiyomi.anime.domain.track.interactor.GetTracksPerManga
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

@RunWith(AndroidJUnit4::class)
internal class AnimeFullFlowE2ETest : LocalMediaE2ETest() {
    @Test
    fun libraryCategoriesEditedSeriesSeasonsAndEpisodeActionsPersist() {
        useLocalStorage()
        val preferences = Injekt.get<AnimeLibraryPreferences>()
        setForTest(preferences.categoryTabs(), true)
        setForTest(preferences.showHiddenCategories(), false)
        val series = runBlocking { seedSeries() }
        val title = "Edited show $unique"
        val notes = "Viewer note $unique"
        val (regular, hidden) = runBlocking {
            val shelf = createCategory("Shows $unique")
            val privateShelf = createCategory("Private $unique")
            val ids = listOf(shelf.id, privateShelf.id)
            val id = series.parent.id
            Injekt.get<SetMangaCategories>().await(id, ids)
            assertEquals(HideCategory.Result.Success, Injekt.get<HideCategory>().await(privateShelf))
            val assigned = Injekt.get<GetCategories>().await(id)
            assertEquals(ids.toSet(), assigned.map { it.id }.toSet())
            assertTrue(assigned.single { it.id == privateShelf.id }.hidden)
            editTitle(id, title)
            assertTrue(Injekt.get<UpdateMangaNotes>()(id, notes))
            shelf to privateShelf
        }

        select("nav_anime")
        node(hasTestTag("anime.library.category.${regular.id}")).performScrollTo().performClick()
        val hiddenTab = hasTestTag("anime.library.category.${hidden.id}")
        gone(hiddenTab)
        preferences.showHiddenCategories().set(true)
        node(hiddenTab).performScrollTo().assertIsDisplayed()
        preferences.showHiddenCategories().set(false)
        gone(hiddenTab)
        tag("anime.library.item.${series.parent.id}").performClick()
        tag("anime.detail.title").assertTextEquals(title)
        node(hasText(notes)).performScrollTo().assertIsDisplayed()
        val list = hasTestTag("anime.detail.list")
        scrollTo(hasTestTag("anime.season.${series.season.id}"), list).performClick()
        visibleText(series.season.title)
        val id = series.episodes.first().id
        val get = Injekt.get<GetEpisode>()
        for (marked in listOf(true, false)) {
            for (action in listOf("bookmark", "filler", "seen")) {
                scrollTo(hasTestTag("anime.episode.$id.$action"), list).performClick()
                await("episode $action = $marked") {
                    val episode = checkNotNull(get.await(id))
                    when (action) {
                        "bookmark" -> episode.bookmark
                        "filler" -> episode.fillermark
                        else -> episode.seen
                    } == marked
                }
            }
        }
    }

    private fun editTitle(id: Long, title: String) {
        val editor = Injekt.get<SetCustomMangaInfo>()
        val original = Injekt.get<GetCustomMangaInfo>().get(id)
        preserveEdits(File(context.getExternalFilesDir(null) ?: context.filesDir, "anime-edits.json"))
        onCleanup { editor.set(original ?: CustomMangaInfo(id, null)) }
        editor.set(CustomMangaInfo(id, title = title))
    }

    private suspend fun createCategory(name: String): Category {
        val result = Injekt.get<CreateCategoryWithName>().await(name)
        check(result is CreateCategoryWithName.Result.Success)
        val category = Injekt.get<GetCategories>().await().single { it.name == name }
        onCleanup { Injekt.get<CategoryRepository>().delete(category.id) }
        return category
    }

    @Test
    fun savedSearchAppearsInAnimeFeed() {
        useLocalStorage()
        val name = "Anime feed $unique"
        val series = runBlocking {
            val series = seedSeries()
            val search = SavedSearch(-1, LocalAnimeSource.ID, name, query = unique, filtersJson = null)
            val searchId = checkNotNull(Injekt.get<InsertSavedSearch>().await(search))
            onCleanup { Injekt.get<DeleteSavedSearchById>().await(searchId) }
            val feed = FeedSavedSearch(-1, LocalAnimeSource.ID, searchId, global = true, feedOrder = 0)
            val feedId = checkNotNull(Injekt.get<InsertFeedSavedSearch>().await(feed))
            onCleanup { Injekt.get<DeleteFeedSavedSearchById>().await(feedId) }
            series
        }
        select("nav_browse")
        select("browse_anime")
        select("browse_anime_feed")
        visibleText(name)
        visibleText(series.parent.title)
    }

    @Test
    fun luaButtonsCanBeFavoritedReorderedAndDeleted() {
        val repository = Injekt.get<CustomButtonRepository>()
        val buttons = Injekt.get<GetCustomButtons>()
        val original = runBlocking { buttons.getAll() }
        // Setting a primary button clears the previous favorite. Reordering also renumbers other rows.
        onCleanup {
            repository.updatePartialCustomButtons(
                original.map { CustomButtonUpdate(it.id, isFavorite = it.isFavorite, sortIndex = it.sortIndex) },
            )
        }
        val (first, second) = runBlocking {
            suspend fun create(name: String, script: String): CustomButton {
                val result = Injekt.get<CreateCustomButton>().await(name, script, longPressContent = "", onStartup = "")
                assertEquals(CreateCustomButton.Result.Success, result)
                val button = buttons.getAll().single { it.name == name }
                onCleanup { repository.deleteCustomButton(button.id) }
                return button
            }
            val first = create("Pause $unique", "mp.command('cycle pause')")
            val second = create("Seek $unique", "mp.command('seek 5')")
            Injekt.get<ToggleFavoriteCustomButton>().await(second)
            assertEquals(second.id, buttons.getAll().single { it.isFavorite }.id)
            assertEquals(ReorderCustomButton.Result.Success, Injekt.get<ReorderCustomButton>().moveUp(second))
            assertEquals(listOf(second.id, first.id), buttons.getAll().takeLast(2).map { it.id })
            first to second
        }

        openSettings()
        scrollTo(hasTestTag("settings_player")).performClick()
        scrollTo(hasText(label(AYMR.strings.pref_player_custom_button))).performClick()
        tag("anime_custom_button_add")
        scrollTo(hasText(second.name))
        scrollTo(hasText(second.content))
        scrollTo(hasText(first.name))
        runBlocking {
            for (button in listOf(first, second)) {
                assertEquals(DeleteCustomButton.Result.Success, Injekt.get<DeleteCustomButton>().await(button.id))
            }
            assertEquals(original.map { it.id }, buttons.getAll().map { it.id })
        }
        gone(hasText(first.name))
        gone(hasText(second.name))
    }

    @Test
    fun mpvPlaysFileAndLibraryEpisodeAndSavesOnlyLibraryHistoryAndStats() {
        useLocalStorage()
        with(Injekt.get<PlayerPreferences>()) {
            setForTest(defaultPlayerOrientationType(), PlayerOrientation.Portrait)
            setForTest(aniSkipEnabled(), false)
            setForTest(autoplayEnabled(), false)
            setForTest(pipOnExit(), false)
            setForTest(rememberPlayerBrightness(), false)
            setForTest(rememberPlayerVolume(), false)
            setForTest(playerSpeed(), 1f)
            setForTest(progressPreference(), 0.85f)
        }
        setForTest(Injekt.get<AdvancedPlayerPreferences>().mpvUserFiles(), false)
        val series = runBlocking { seedSeries() }
        val season = series.season
        val episode = series.episodes.first()
        val history = Injekt.get<GetHistory>()
        val get = Injekt.get<GetEpisode>()
        val initial = stats()
        val clipTitle = "Local clip $unique"
        play(PlayerActivity.newFileIntent(context, series.clip, clipTitle), clipTitle)
        runBlocking {
            assertTrue(history.await(season.id).isEmpty())
            assertEquals(0L, checkNotNull(get.await(episode.id)).lastSecondSeen)
        }
        assertEquals(initial.watchMillis, stats().watchMillis)

        play(PlayerActivity.newIntent(context, season.id, episode.id), episode.name) { view ->
            await("first MPV checkpoint and watch time", 30_000) {
                val row = checkNotNull(get.await(episode.id))
                row.lastSecondSeen > 0 && row.totalSeconds == 24_000L && !row.seen &&
                    history.await(season.id).any { it.chapterId == episode.id && it.readDuration > 0 }
            }
            // Seek across the completion threshold using the actual native player.
            view.commandSeek()
            await("completed playback checkpoint") { get.await(episode.id)?.seen == true }
        }
        await("saved watch history after player teardown") {
            history.await(season.id).any { it.chapterId == episode.id && it.readAt != null && it.readDuration > 0 }
        }
        val saved = runBlocking { checkNotNull(get.await(episode.id)) }
        assertTrue(saved.seen)
        assertTrue(saved.lastSecondSeen in 20_400L..24_000L)
        val updated = stats()
        assertTrue(updated.watchMillis > initial.watchMillis)
        assertTrue(updated.seen > initial.seen)
        select("nav_history")
        select("history_anime")
        visibleText(season.title)
        select("nav_more")
        more("anime_stats")
        text(AYMR.strings.label_watched_duration)
        scrollTo(hasText(label(AYMR.strings.label_watched_episodes)))
    }

    private fun stats() = runBlocking {
        AnimeStatsScreenModel.summarize(
            Injekt.get<GetLibraryManga>().await(),
            withTimeout(10_000) { Injekt.get<GetTracksPerManga>().subscribe().first() },
            Injekt.get<GetTotalReadDuration>().await(),
        )
    }

    private fun AniyomiMPVView.commandSeek() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            checkNotNull(mpv).command("seek", "21", "absolute+exact")
        }
    }

    private fun play(intent: Intent, expectedTitle: String, onPlaying: (AniyomiMPVView) -> Unit = {}) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<PlayerActivity>(intent).use { scenario ->
            lateinit var view: AniyomiMPVView
            await("MPV video output for $expectedTitle", 45_000) {
                var playing = false
                scenario.onActivity { activity ->
                    val content = activity.findViewById<ViewGroup>(android.R.id.content)
                    val surface = content.descendants.filterIsInstance<AniyomiMPVView>().singleOrNull()
                        ?: return@onActivity
                    val engine = surface.mpv ?: return@onActivity
                    view = surface
                    playing = activity.active && engine.isInitialized && surface.holder.surface.isValid &&
                        engine.getPropertyString("media-title")?.contains(expectedTitle) == true &&
                        engine.getPropertyInt("video-params/w") == 160 && engine.getPropertyInt("video-params/h") == 90 &&
                        (engine.getPropertyDouble("time-pos") ?: 0.0) > 0.5
                }
                playing
            }
            val cast = hasText("Cast", substring = true, ignoreCase = true) or
                hasContentDescription("Cast", substring = true, ignoreCase = true)
            compose.onAllNodes(cast, useUnmergedTree = true).assertCountEquals(0)
            onPlaying(view)
            scenario.onActivity { it.finish() }
            await("PlayerActivity destruction") { scenario.state == Lifecycle.State.DESTROYED }
            assertTrue(view.isExiting)
            assertNull(view.mpv)
        }
    }
}
