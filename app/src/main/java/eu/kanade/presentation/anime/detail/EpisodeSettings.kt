package eu.kanade.presentation.anime.detail

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import eu.kanade.presentation.anime.components.AnimeFilterSetting
import eu.kanade.presentation.anime.components.AnimeSettingsSheet
import eu.kanade.presentation.anime.components.AnimeSortSetting
import eu.kanade.tachiyomi.anime.ui.detail.AnimeDetails
import eu.kanade.tachiyomi.anime.ui.detail.AnimeScreenModel
import eu.kanade.tachiyomi.anime.ui.detail.EpisodeFilter
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.core.common.preference.TriState
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.CheckboxItem
import tachiyomi.presentation.core.components.RadioItem
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun EpisodeSettings(details: AnimeDetails, model: AnimeScreenModel, onDismiss: () -> Unit) {
    val anime = details.anime
    AnimeSettingsSheet(tag = "anime.episodes.settings", onDismiss = onDismiss) { page ->
        when (page) {
            0 -> {
                EpisodeFilter.entries.forEach { filter ->
                    val label = when (filter) {
                        EpisodeFilter.Unseen -> AYMR.strings.action_filter_unseen
                        EpisodeFilter.Downloaded -> MR.strings.label_downloaded
                        EpisodeFilter.Bookmarked -> MR.strings.action_filter_bookmarked
                        EpisodeFilter.Filler -> AYMR.strings.action_filter_fillermarked
                    }
                    val forced = filter == EpisodeFilter.Downloaded && details.downloadedOnly
                    AnimeFilterSetting(
                        tag = "anime.episodes.filter.$filter",
                        label = stringResource(label),
                        state = if (forced) TriState.ENABLED_IS else filter.state(anime),
                        enabled = !forced,
                        onChange = { model.filter(filter, it) },
                    )
                }
                TextButton(onClick = { model.resetFlags() }, modifier = Modifier.testTag("anime.episodes.reset")) {
                    Text(stringResource(MR.strings.action_reset))
                }
            }
            1 -> {
                listOf(
                    MR.strings.sort_by_source to Anime.EPISODE_SORTING_SOURCE,
                    AYMR.strings.sort_by_episode_number to Anime.EPISODE_SORTING_NUMBER,
                    MR.strings.sort_by_upload_date to Anime.EPISODE_SORTING_UPLOAD_DATE,
                    MR.strings.action_sort_alpha to Anime.EPISODE_SORTING_ALPHABET,
                ).forEach { (label, flag) ->
                    AnimeSortSetting(
                        tag = "anime.episodes.sort.$flag",
                        label = stringResource(label),
                        descending = anime.sortDescending().takeIf { anime.sorting == flag },
                        sort = { model.sort(flag) },
                    )
                }
            }
            2 -> {
                listOf(
                    MR.strings.show_title to Anime.EPISODE_DISPLAY_NAME,
                    AYMR.strings.show_episode_number to Anime.EPISODE_DISPLAY_NUMBER,
                ).forEach { (label, flag) ->
                    Box(Modifier.testTag("anime.episodes.display.$flag")) {
                        RadioItem(stringResource(label), anime.displayMode == flag) {
                            model.display(flag)
                        }
                    }
                }
                CheckboxItem(stringResource(AYMR.strings.show_episode_previews), anime.showPreviews()) {
                    model.togglePreviews()
                }
                CheckboxItem(stringResource(AYMR.strings.show_episode_summaries), anime.showSummaries()) {
                    model.toggleSummaries()
                }
            }
        }
    }
}
