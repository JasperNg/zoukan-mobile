package eu.kanade.tachiyomi.e2e.features

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.AppTheme
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.i18n.sy.SYMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@RunWith(AndroidJUnit4::class)
internal class UnifiedNavigationE2ETest : FeatureE2ETest() {
    @Test
    fun sixDestinationsSwitchMediaAndBrowseAllFourPages() {
        tag("nav_library").assertIsSelected()
        select("nav_anime")
        tag("anime.library")
        select("nav_library")
        for (tab in listOf("updates", "history")) {
            select("nav_$tab")
            tag("${tab}_manga").assertIsSelected()
            select("${tab}_anime")
            select("${tab}_manga")
        }

        select("nav_browse")
        for (page in listOf("sources", "extensions", "feed", "migrate")) {
            for (medium in listOf("manga", "anime")) {
                select("browse_$medium")
                select("browse_${medium}_$page")
            }
        }
        select("nav_more")
        scrollTo(hasTestTag("more_settings"))
    }

    @Test
    fun moreOpensBothDownloadQueuesCategoryEditorsAndStatistics() {
        select("nav_more")
        for (medium in listOf("manga", "anime")) {
            more("${medium}_downloads")
            text(MR.strings.label_download_queue)
            if (medium == "anime") text(AYMR.strings.label_anime)
            up()

            more("${medium}_categories")
            text(MR.strings.action_edit_categories)
            if (medium == "anime") tag("anime_category_add_button")
            up()

            more("${medium}_stats")
            text(MR.strings.label_stats)
            if (medium == "anime") text(AYMR.strings.label_anime)
            up()
        }
        tag("nav_more").assertIsSelected()
    }

    @Test
    fun dataAndStorageOffersAllBackupScopesAndSyncYomiWithoutDrive() {
        select("nav_more")
        more("data_storage")
        text(MR.strings.label_data_storage)
        // A lazy list only composes the visible rows. Inspect overlapping viewports to its end.
        val drive = hasText("Google Drive", substring = true, ignoreCase = true) or
            hasContentDescription("Google Drive", substring = true, ignoreCase = true)
        val settings = node(verticalList)
        for (page in 0..40) {
            compose.onAllNodes(drive, useUnmergedTree = true).assertCountEquals(0)
            val viewport = settings.fetchSemanticsNode()
            val range = viewport.config[SemanticsProperties.VerticalScrollAxisRange]
            if (range.value() >= range.maxValue()) break
            check(page < 40) { "Data & Storage did not reach the bottom" }
            settings.performSemanticsAction(SemanticsActions.ScrollBy) { scroll ->
                check(scroll(0f, viewport.size.height * 0.7f))
            }
            compose.waitForIdle()
        }
        listOf(
            MR.strings.pref_create_backup,
            KMR.strings.backup_create_manga,
            KMR.strings.backup_create_anime,
            MR.strings.pref_restore_backup,
            KMR.strings.backup_restore_manga,
            KMR.strings.backup_restore_anime,
        ).forEach { scrollTo(hasText(label(it))) }

        scrollTo(hasText(label(SYMR.strings.pref_sync_service))).performClick()
        val dialog = hasAnyAncestor(isDialog())
        for (option in listOf(MR.strings.off, SYMR.strings.syncyomi, KMR.strings.web_dav)) {
            node(dialog and hasText(label(option))).assertIsDisplayed()
        }
        compose.onAllNodes(drive, useUnmergedTree = true).assertCountEquals(0)
        node(dialog and hasText(label(MR.strings.action_cancel))).performClick()
        up()
        tag("nav_more").assertIsSelected()
    }

    @Test
    fun settingsOpensAppearanceReaderPlayerButtonsBothStoresAndTracking() {
        // Appearance only displays the palette editor for the custom theme.
        setForTest(Injekt.get<UiPreferences>().appTheme, AppTheme.CUSTOM)
        openSettings()
        scrollTo(hasText(label(MR.strings.pref_category_appearance))).performClick()
        scrollTo(hasText(label(KMR.strings.pref_custom_color)))
        up()

        scrollTo(hasTestTag("settings_reader")).performClick()
        scrollTo(hasText(label(MR.strings.pref_viewer_type)))
        up()

        scrollTo(hasTestTag("settings_player")).performClick()
        scrollTo(hasText(label(AYMR.strings.pref_player_custom_button))).performClick()
        tag("anime_custom_button_add")
        up()
        up()

        for (medium in listOf("manga", "anime")) {
            scrollTo(hasTestTag("settings_${medium}_browse")).performClick()
            scrollTo(hasText(label(MR.strings.extensionStores))).performClick()
            tag("${medium}_extension_stores")
            tag("${medium}_extension_stores_add_button")
            up()
            up()
        }
        scrollTo(hasText(label(MR.strings.pref_category_tracking))).performClick()
        scrollTo(hasText(label(MR.strings.services)))
        up()
        text(MR.strings.label_settings)
    }
}
