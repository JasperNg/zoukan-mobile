package eu.kanade.presentation.anime.category

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.plus

/** Drag handles and equivalent accessibility actions shared by the ordered anime lists. */
@Composable
internal fun <T> ReorderableAnimeList(
    entries: List<T>,
    padding: PaddingValues,
    id: (T) -> Long,
    onMove: (T, Int) -> Unit,
    listState: LazyListState = rememberLazyListState(),
    content: @Composable ReorderableCollectionItemScope.(T) -> Unit,
) {
    val displayed = remember { entries.toMutableStateList() }
    val contentPadding = padding + PaddingValues(horizontal = 16.dp, vertical = 8.dp)
    val reorderable = rememberReorderableLazyListState(listState, contentPadding) { from, to ->
        if (from.index in displayed.indices && to.index in displayed.indices) {
            val moved = displayed.removeAt(from.index)
            displayed.add(to.index, moved)
            onMove(moved, to.index)
        }
    }
    LaunchedEffect(entries, reorderable.isAnyItemDragging) {
        if (!reorderable.isAnyItemDragging && displayed != entries) {
            displayed.clear()
            displayed.addAll(entries)
        }
    }
    val up = stringResource(KMR.strings.action_move_up)
    val down = stringResource(KMR.strings.action_move_down)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(displayed, key = { _, item -> id(item) }) { index, entry ->
            ReorderableItem(reorderable, id(entry)) {
                Box(
                    Modifier.animateItem().semantics {
                        customActions = buildList {
                            if (index > 0) {
                                add(
                                    CustomAccessibilityAction(up) {
                                        onMove(entry, index - 1)
                                        true
                                    },
                                )
                            }
                            if (index < displayed.lastIndex) {
                                add(
                                    CustomAccessibilityAction(down) {
                                        onMove(entry, index + 1)
                                        true
                                    },
                                )
                            }
                        }
                    },
                ) {
                    content(entry)
                }
            }
        }
    }
}
