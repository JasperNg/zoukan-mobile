package eu.kanade.presentation.anime.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.BookmarkRemove
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import eu.kanade.tachiyomi.anime.ui.detail.EpisodeBatchAction
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource

internal data class EpisodeTarget(
    val id: Long,
    val bookmarked: Boolean,
    val local: Boolean,
    val fillermarked: Boolean = false,
)

internal class EpisodeSelection {
    var ids by mutableStateOf(emptySet<Long>())
        private set

    val active get() = ids.isNotEmpty()

    fun toggle(id: Long) {
        ids = if (id in ids) ids - id else ids + id
    }

    fun toggleGroup(group: Set<Long>) {
        ids = if (ids.containsAll(group)) ids - group else ids + group
    }

    fun selectAll(items: List<EpisodeTarget>) {
        ids = items.mapTo(mutableSetOf()) { it.id }
    }

    fun retain(items: List<EpisodeTarget>) {
        if (active) ids = ids.intersect(items.map { it.id }.toSet())
    }

    fun clear() {
        ids = emptySet()
    }
}

@Composable
internal fun EpisodeSelectionBar(
    selection: EpisodeSelection,
    items: List<EpisodeTarget>,
    downloaded: Set<Long>,
    queued: Set<Long>,
    onBatch: (Set<Long>, EpisodeBatchAction) -> Unit,
) {
    if (!selection.active) return
    val targets = items.filter { it.id in selection.ids }.distinctBy { it.id }
    val remote = targets.filterNot { it.local }.map { it.id }.toSet()
    val addBookmark = targets.any { !it.bookmarked }
    val addFillermark = targets.any { !it.fillermarked }
    val pending = remote - downloaded - queued
    val removable = remote.intersect(downloaded)
    var confirm by remember { mutableStateOf(false) }
    fun apply(action: EpisodeBatchAction, ids: Set<Long> = targets.map { it.id }.toSet()) {
        if (ids.isNotEmpty()) onBatch(ids, action)
        selection.clear()
    }
    AnimeBottomActions(Modifier.testTag("anime.episodes.selection")) {
        AnimeAction(
            if (addBookmark) Icons.Outlined.BookmarkAdd else Icons.Outlined.BookmarkRemove,
            stringResource(if (addBookmark) AYMR.strings.action_bookmark_episode else AYMR.strings.action_remove_bookmark_episode),
            "anime.episodes.selection.bookmark",
        ) { apply(if (addBookmark) EpisodeBatchAction.Bookmark else EpisodeBatchAction.Unbookmark) }
        AnimeAction(
            if (addFillermark) Icons.AutoMirrored.Outlined.Label else Icons.AutoMirrored.Filled.Label,
            stringResource(if (addFillermark) AYMR.strings.action_fillermark_episode else AYMR.strings.action_remove_fillermark_episode),
            "anime.episodes.selection.filler",
        ) { apply(if (addFillermark) EpisodeBatchAction.Fillermark else EpisodeBatchAction.Unfillermark) }
        AnimeAction(Icons.Outlined.Visibility, stringResource(AYMR.strings.action_mark_as_seen), "anime.episodes.selection.seen") {
            apply(EpisodeBatchAction.Seen)
        }
        AnimeAction(Icons.Outlined.VisibilityOff, stringResource(AYMR.strings.action_mark_as_unseen), "anime.episodes.selection.unseen") {
            apply(EpisodeBatchAction.Unseen)
        }
        if (pending.isNotEmpty()) {
            AnimeAction(Icons.Outlined.Download, stringResource(MR.strings.action_download), "anime.episodes.selection.download") {
                apply(EpisodeBatchAction.Download, pending)
            }
        }
        if (removable.isNotEmpty()) {
            AnimeAction(Icons.Outlined.DeleteOutline, stringResource(MR.strings.action_delete), "anime.episodes.selection.delete") {
                confirm = true
            }
        }
    }
    if (confirm) {
        AnimeConfirmDialog(
            title = stringResource(MR.strings.action_delete),
            text = stringResource(AYMR.strings.confirm_delete_episodes),
            tag = "anime.episodes.selection.delete",
            onDismiss = { confirm = false },
        ) { apply(EpisodeBatchAction.Delete, removable) }
    }
}
