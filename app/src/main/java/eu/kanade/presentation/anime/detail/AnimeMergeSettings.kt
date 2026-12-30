package eu.kanade.presentation.anime.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.anime.components.AnimeAction
import eu.kanade.presentation.anime.components.AnimeCancelButton
import eu.kanade.presentation.anime.components.AnimeCover
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.anime.ui.detail.AnimeDetailData
import exh.source.MERGED_SOURCE_ID
import tachiyomi.anime.domain.manga.model.MergedMangaReference
import tachiyomi.i18n.MR
import tachiyomi.i18n.ank.ANKMR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.components.CheckboxItem
import tachiyomi.presentation.core.components.HeadingItem
import tachiyomi.presentation.core.components.RadioItem
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
internal fun AnimeMergeSettings(
    data: AnimeDetailData,
    onDismiss: () -> Unit,
    onOpen: (Long) -> Unit,
    onSave: (List<MergedMangaReference>) -> Unit,
) {
    val sources = remember { Injekt.get<AnimeSourceManager>() }
    var main by remember(data.references) {
        mutableStateOf(data.references.firstOrNull { it.animeSourceId == MERGED_SOURCE_ID })
    }
    var children by remember(data.references) {
        mutableStateOf(data.references.filterNot { it.animeSourceId == MERGED_SOURCE_ID }.sortedBy { it.chapterPriority })
    }
    fun replace(value: MergedMangaReference) {
        children = children.map { if (it.id == value.id) value else it }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("anime.merge"),
        title = { Text(stringResource(SYMR.strings.merge_settings)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (children.isEmpty()) Text(stringResource(SYMR.strings.merged_references_invalid))
                if (main != null) {
                    HeadingItem(SYMR.strings.deduplication_mode)
                    listOf(
                        SYMR.strings.no_dedupe to MergedMangaReference.CHAPTER_SORT_NONE,
                        SYMR.strings.dedupe_priority to MergedMangaReference.CHAPTER_SORT_PRIORITY,
                        ANKMR.strings.dedupe_most_episodes to MergedMangaReference.CHAPTER_SORT_MOST_CHAPTERS,
                        ANKMR.strings.dedupe_highest_episode to MergedMangaReference.CHAPTER_SORT_HIGHEST_CHAPTER_NUMBER,
                    ).forEach { (label, mode) ->
                        RadioItem(stringResource(label), mode == main?.chapterSortMode) {
                            main = main?.copy(chapterSortMode = mode)
                        }
                    }
                }
                HeadingItem(SYMR.strings.deduplication_entry_info)
                children.forEachIndexed { index, ref ->
                    val owner = data.children[ref.animeId]
                    val name = sources.getOrStub(ref.animeSourceId).name
                    val tag = "anime.merge.${ref.id}"
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth().testTag("$tag.info").clickable(enabled = owner != null) {
                            children = children.map { it.copy(isInfoManga = it.id == ref.id) }
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = ref.isInfoManga, onClick = null, modifier = Modifier.padding(12.dp))
                        Text(name.ifBlank { ref.animeUrl }, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        if (index > 0 && main?.chapterSortMode == MergedMangaReference.CHAPTER_SORT_PRIORITY) {
                            AnimeAction(Icons.Outlined.ArrowUpward, stringResource(SYMR.strings.dedupe_priority), "$tag.up") {
                                children = children.toMutableList().apply { add(index - 1, removeAt(index)) }
                            }
                        }
                    }
                    if (owner != null) {
                        TextButton(onClick = { onOpen(owner.id) }, modifier = Modifier.testTag("$tag.open")) {
                            AnimeCover(
                                owner,
                                Modifier.padding(end = 12.dp).width(32.dp).aspectRatio(2f / 3).clip(MaterialTheme.shapes.extraSmall),
                            )
                            Text(owner.title, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    CheckboxItem(stringResource(ANKMR.strings.episode_updates_merged_entry), ref.getChapterUpdates) {
                        replace(ref.copy(getChapterUpdates = !ref.getChapterUpdates))
                    }
                    CheckboxItem(stringResource(ANKMR.strings.download_merged_anime_entry), ref.downloadEpisodes) {
                        replace(ref.copy(downloadChapters = !ref.downloadEpisodes))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = children.isNotEmpty(),
                modifier = Modifier.testTag("anime.merge.save"),
                onClick = {
                    onSave(listOfNotNull(main) + children.mapIndexed { i, ref -> ref.copy(chapterPriority = i) })
                },
            ) { Text(stringResource(MR.strings.action_save)) }
        },
        dismissButton = { AnimeCancelButton(onDismiss) },
    )
}
