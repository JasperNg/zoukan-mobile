package eu.kanade.presentation.anime.library

import android.content.res.Configuration
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import eu.kanade.presentation.anime.components.AnimeFilterSetting
import eu.kanade.presentation.anime.components.AnimeSettingsSheet
import eu.kanade.presentation.anime.components.AnimeSortSetting
import eu.kanade.tachiyomi.anime.preferences.AnimeLibraryPreferences
import eu.kanade.tachiyomi.anime.ui.library.AnimeLibraryFilter
import eu.kanade.tachiyomi.anime.ui.library.AnimeLibraryScreenModel
import tachiyomi.anime.domain.library.model.LibraryDisplayMode
import tachiyomi.anime.domain.library.model.LibrarySort
import tachiyomi.core.common.preference.TriState
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.components.CheckboxItem
import tachiyomi.presentation.core.components.HeadingItem
import tachiyomi.presentation.core.components.LabeledCheckbox
import tachiyomi.presentation.core.components.SettingsChipRow
import tachiyomi.presentation.core.components.SettingsItemsPaddings
import tachiyomi.presentation.core.components.SliderItem
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

@Composable
internal fun AnimeLibrarySettings(
    model: AnimeLibraryScreenModel,
    state: AnimeLibraryScreenModel.State,
    onDismiss: () -> Unit,
) {
    AnimeSettingsSheet(tag = "anime.library.settings", onDismiss = onDismiss) { page ->
        when (page) {
            0 -> {
                AnimeLibraryFilter.entries.forEach { filter ->
                    val forced = filter == AnimeLibraryFilter.Downloaded && state.options.downloadedOnly
                    AnimeFilterSetting(
                        tag = "anime.library.filter.$filter",
                        label = stringResource(filter.label),
                        state = if (forced) TriState.ENABLED_IS else state.options.filters[filter] ?: TriState.DISABLED,
                        enabled = !forced,
                        onChange = { model.setFilter(filter, it) },
                    )
                }
                TextButton(onClick = model::clearFilters, modifier = Modifier.testTag("anime.library.filter.reset")) {
                    Text(stringResource(MR.strings.action_reset))
                }
            }
            1 -> LibrarySortOptions(state.options.sorting(state.current?.category), model::sort)
            2 -> DisplayOptions(model.preferences, state.options.display)
        }
    }
}

@Composable
private fun LibrarySortOptions(sort: LibrarySort, onSort: (LibrarySort.Type) -> Unit) {
    listOf(
        MR.strings.action_sort_alpha to LibrarySort.Type.Alphabetical,
        AYMR.strings.action_sort_total_episodes to LibrarySort.Type.TotalChapters,
        AYMR.strings.action_sort_last_seen to LibrarySort.Type.LastRead,
        AYMR.strings.action_sort_last_anime_update to LibrarySort.Type.LastUpdate,
        AYMR.strings.action_sort_unseen_count to LibrarySort.Type.UnreadCount,
        AYMR.strings.action_sort_latest_episode to LibrarySort.Type.LatestChapter,
        AYMR.strings.action_sort_episode_fetch_date to LibrarySort.Type.ChapterFetchDate,
        MR.strings.action_sort_date_added to LibrarySort.Type.DateAdded,
        MR.strings.action_sort_tracker_score to LibrarySort.Type.TrackerMean,
        AYMR.strings.action_sort_airing_time to LibrarySort.Type.AiringTime,
        SYMR.strings.tag_sorting to LibrarySort.Type.TagList,
        MR.strings.action_sort_random to LibrarySort.Type.Random,
    ).forEach { (label, type) ->
        AnimeSortSetting(
            tag = "anime.library.sort.$type",
            label = stringResource(label),
            descending = (!sort.isAscending).takeIf { sort.type == type },
            sort = { onSort(type) },
        )
    }
}

@Composable
internal fun AnimeLibraryPreferences.columns() = if (
    LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
) {
    landscapeColumns()
} else {
    portraitColumns()
}

@Composable
private fun DisplayOptions(prefs: AnimeLibraryPreferences, mode: LibraryDisplayMode) {
    SettingsChipRow(MR.strings.action_display_mode) {
        listOf(
            MR.strings.action_display_grid to LibraryDisplayMode.CompactGrid,
            MR.strings.action_display_comfortable_grid to LibraryDisplayMode.ComfortableGrid,
            KMR.strings.action_display_comfortable_grid_panorama to LibraryDisplayMode.ComfortableGridPanorama,
            MR.strings.action_display_cover_only_grid to LibraryDisplayMode.CoverOnlyGrid,
            MR.strings.action_display_list to LibraryDisplayMode.List,
        ).forEach { (label, option) ->
            FilterChip(
                modifier = Modifier.testTag("anime.library.display.$option"),
                selected = option == mode,
                onClick = { prefs.displayMode().set(option) },
                label = { Text(stringResource(label)) },
            )
        }
    }
    if (mode != LibraryDisplayMode.List) {
        val pref = prefs.columns()
        val columns by pref.collectAsState()
        SliderItem(
            value = columns,
            valueRange = 0..10,
            label = stringResource(AYMR.strings.pref_library_anime_columns),
            onChange = pref::set,
            valueString = if (columns > 0) columns.toString() else stringResource(MR.strings.label_auto),
        )
    }
    HeadingItem(MR.strings.tabs_header)
    val showHidden by prefs.showHiddenCategories().collectAsState()
    LabeledCheckbox(
        label = stringResource(KMR.strings.action_show_hidden_categories),
        checked = showHidden,
        onCheckedChange = prefs.showHiddenCategories()::set,
        modifier = Modifier.padding(horizontal = SettingsItemsPaddings.Horizontal).testTag("anime.library.showHidden"),
    )
    CheckboxItem(stringResource(MR.strings.action_display_show_tabs), prefs.categoryTabs())
    CheckboxItem(stringResource(MR.strings.action_display_show_number_of_items), prefs.categoryNumberOfItems())
    HeadingItem(MR.strings.overlay_header)
    CheckboxItem(stringResource(AYMR.strings.action_display_show_continue_watching_button), prefs.showContinueReadingButton())
    CheckboxItem(stringResource(AYMR.strings.action_display_download_badge_anime), prefs.downloadBadge())
    CheckboxItem(stringResource(AYMR.strings.action_display_unseen_badge), prefs.unreadBadge())
    CheckboxItem(stringResource(MR.strings.action_display_language_badge), prefs.languageBadge())
    CheckboxItem(stringResource(KMR.strings.action_display_source_badge), prefs.sourceBadge())
}
