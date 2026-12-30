package eu.kanade.presentation.anime.browse

import android.graphics.drawable.Drawable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.anime.ui.browse.AnimeSourcesScreenModel
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.util.system.LocaleHelper
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.ListGroupHeader
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.EmptyScreenAction
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.source.local.entries.anime.LocalAnimeSource

private const val LAST_USED = "last_used"

@Composable
internal fun AnimeSourcesContent(
    state: AnimeSourcesScreenModel.State,
    lastUsed: Long,
    padding: PaddingValues,
    icon: (Long) -> Drawable?,
    onClick: (Long) -> Unit,
    onLatest: (Long) -> Unit,
    onPin: (Long) -> Unit,
    onHide: (Long) -> Unit,
    onFilter: () -> Unit,
) {
    if (state.loading) {
        LoadingScreen()
        return
    }
    if (state.visible.isEmpty()) {
        EmptyScreen(
            stringRes = MR.strings.source_empty_screen,
            modifier = Modifier.padding(padding),
            actions = persistentListOf(EmptyScreenAction(MR.strings.action_filter, Icons.Outlined.FilterList, onFilter)),
        )
        return
    }
    val context = LocalContext.current
    val groups = remember(state, lastUsed) {
        val (pinned, others) = state.visible.partition { it.id.toString() in state.pinned }
        buildList {
            state.visible.find { it.id == lastUsed }?.let { add(LAST_USED to listOf(it)) }
            if (pinned.isNotEmpty()) add(null to pinned)
            val languages = others.groupBy { it.lang }
            languages.keys.sortedWith(LocaleHelper.comparator).forEach { add(it to languages.getValue(it)) }
        }
    }
    var options by remember { mutableStateOf<AnimeCatalogueSource?>(null) }
    LazyColumn(contentPadding = padding) {
        groups.forEach { (language, sources) ->
            item {
                ListGroupHeader(
                    text = when (language) {
                        LAST_USED -> stringResource(MR.strings.last_used_source)
                        null -> stringResource(MR.strings.pinned_sources)
                        else -> LocaleHelper.getSourceDisplayName(language, context)
                    },
                    count = sources.size,
                )
            }
            items(sources, key = { "$language:${it.id}" }) { source ->
                val pinned = source.id.toString() in state.pinned
                ListItem(
                    modifier = Modifier
                        .testTag("anime_source_item")
                        .combinedClickable(
                            onClick = { onClick(source.id) },
                            onLongClick = { options = source },
                            onLongClickLabel = stringResource(AYMR.strings.action_hide),
                        ),
                    leadingContent = {
                        AsyncImage(
                            model = if (source is LocalAnimeSource) {
                                R.mipmap.ic_local_source
                            } else {
                                icon(source.id) ?: R.mipmap.ic_default_source
                            },
                            contentDescription = null,
                            modifier = Modifier.size(40.dp),
                        )
                    },
                    content = { Text(source.name) },
                    supportingContent = if (pinned || language == LAST_USED) {
                        { Text(LocaleHelper.getSourceDisplayName(source.lang, context)) }
                    } else {
                        null
                    },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (source.supportsLatest) {
                                TextButton(onClick = { onLatest(source.id) }) { Text(stringResource(MR.strings.latest)) }
                            }
                            IconButton(onClick = { onPin(source.id) }) {
                                Icon(
                                    if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                                    stringResource(if (pinned) MR.strings.action_unpin else MR.strings.action_pin),
                                    tint = if (pinned) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                                )
                            }
                        }
                    },
                )
            }
        }
    }
    options?.let { source ->
        AlertDialog(
            onDismissRequest = { options = null },
            title = { Text(source.name) },
            confirmButton = {
                TextButton(onClick = {
                    onHide(source.id)
                    options = null
                }) { Text(stringResource(AYMR.strings.action_hide)) }
            },
            dismissButton = { TextButton(onClick = { options = null }) { Text(stringResource(MR.strings.action_cancel)) } },
        )
    }
}
