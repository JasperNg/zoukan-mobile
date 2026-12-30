package eu.kanade.presentation.anime.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.LocalLibrary
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.more.stats.components.StatsItem
import eu.kanade.presentation.more.stats.components.StatsOverviewItem
import eu.kanade.presentation.util.toDurationString
import eu.kanade.tachiyomi.anime.ui.stats.AnimeStatsScreenModel
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.SectionCard
import tachiyomi.presentation.core.i18n.stringResource
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

@Composable
internal fun AnimeStatsContent(
    stats: AnimeStatsScreenModel.State.Stats,
    padding: PaddingValues,
    trackerName: (Long) -> String,
) {
    val none = stringResource(MR.strings.none)
    val context = LocalContext.current
    val duration = remember(stats.watchMillis, context, none) {
        stats.watchMillis.milliseconds.toDurationString(context, fallback = none)
    }
    LazyColumn(contentPadding = padding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SectionCard(MR.strings.label_overview_section) {
                Row(Modifier.height(IntrinsicSize.Min)) {
                    StatsOverviewItem(
                        stats.titles.toString(),
                        stringResource(MR.strings.in_library),
                        Icons.Outlined.CollectionsBookmark,
                    )
                    StatsOverviewItem(
                        duration,
                        stringResource(AYMR.strings.label_watched_duration),
                        Icons.Outlined.Schedule,
                    )
                    StatsOverviewItem(
                        stats.completed.toString(),
                        stringResource(MR.strings.label_completed_titles),
                        Icons.Outlined.LocalLibrary,
                    )
                }
            }
        }
        item {
            SectionCard(MR.strings.label_titles_section) {
                Row {
                    StatsItem((stats.titles - stats.started).toString(), stringResource(AYMR.strings.unseen))
                    StatsItem(stats.started.toString(), stringResource(MR.strings.label_started))
                    StatsItem(stats.local.toString(), stringResource(MR.strings.label_local))
                }
            }
        }
        item {
            SectionCard(AYMR.strings.episodes) {
                Row {
                    StatsItem(stats.episodes.toString(), stringResource(MR.strings.label_total_chapters))
                    StatsItem(stats.seen.toString(), stringResource(AYMR.strings.label_watched_episodes))
                    StatsItem((stats.episodes - stats.seen).toString(), stringResource(AYMR.strings.unseen))
                }
            }
        }
        item {
            SectionCard(MR.strings.label_tracker_section) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row {
                        StatsItem(stats.trackedTitles.toString(), stringResource(MR.strings.label_tracked_titles))
                        StatsItem(
                            stats.meanScore?.let { "%.2f ★".format(Locale.ENGLISH, it) } ?: stringResource(MR.strings.not_applicable),
                            stringResource(MR.strings.label_mean_score),
                        )
                        StatsItem(stats.trackerCounts.size.toString(), stringResource(MR.strings.label_used))
                    }
                    stats.trackerCounts.forEach { (tracker, count) ->
                        Row(Modifier.fillMaxWidth()) {
                            Text(trackerName(tracker), Modifier.weight(1f))
                            Text(count.toString(), color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}
