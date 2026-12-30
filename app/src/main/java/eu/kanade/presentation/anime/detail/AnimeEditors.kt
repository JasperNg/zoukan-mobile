package eu.kanade.presentation.anime.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.anime.components.AnimeCancelButton
import eu.kanade.tachiyomi.anime.ui.detail.AnimeInfoDraft
import eu.kanade.tachiyomi.animesource.model.SAnime
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.i18n.MR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun AnimeInfoDialog(anime: Anime, onDismiss: () -> Unit, onSave: (AnimeInfoDraft?) -> Unit) {
    var draft by rememberSaveable(anime.id) { mutableStateOf(AnimeInfoDraft(anime)) }
    var statusMenu by remember { mutableStateOf(false) }
    val validCover = draft.thumbnail.isBlank() || draft.thumbnail == anime.thumbnailUrl ||
        draft.thumbnail.trim().toHttpUrlOrNull() != null
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("anime.info"),
        title = { Text(stringResource(SYMR.strings.action_edit_info)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                InfoField("title", stringResource(MR.strings.title), draft.title) { draft = draft.copy(title = it) }
                InfoField("author", stringResource(MR.strings.author), draft.author) { draft = draft.copy(author = it) }
                InfoField("artist", stringResource(MR.strings.artist), draft.artist) { draft = draft.copy(artist = it) }
                InfoField("genres", stringResource(SYMR.strings.genre), draft.genres) { draft = draft.copy(genres = it) }
                InfoField("thumbnail", stringResource(SYMR.strings.thumbnail_url), draft.thumbnail, !validCover) {
                    draft = draft.copy(thumbnail = it)
                }
                OutlinedTextField(
                    value = draft.description,
                    onValueChange = { draft = draft.copy(description = it) },
                    label = { Text(stringResource(SYMR.strings.description_hint, "").trimEnd(' ', ':')) },
                    modifier = Modifier.fillMaxWidth().testTag("anime.info.description"),
                    minLines = 3,
                    maxLines = 8,
                )
                Column {
                    OutlinedButton(
                        onClick = { statusMenu = true },
                        modifier = Modifier.fillMaxWidth().testTag("anime.info.status"),
                    ) {
                        Text(animeStatus(draft.status), modifier = Modifier.weight(1f))
                        Icon(Icons.Outlined.ArrowDropDown, null)
                    }
                    DropdownMenu(expanded = statusMenu, onDismissRequest = { statusMenu = false }) {
                        for (status in SAnime.UNKNOWN..SAnime.ON_HIATUS) {
                            DropdownMenuItem(
                                text = { Text(animeStatus(status.toLong())) },
                                onClick = {
                                    draft = draft.copy(status = status.toLong())
                                    statusMenu = false
                                },
                                modifier = Modifier.testTag("anime.info.status.$status"),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { onSave(null) }, modifier = Modifier.testTag("anime.info.reset")) {
                    Text(stringResource(MR.strings.action_reset))
                }
                TextButton(
                    onClick = { onSave(draft) },
                    enabled = validCover,
                    modifier = Modifier.testTag("anime.info.save"),
                ) { Text(stringResource(MR.strings.action_save)) }
            }
        },
        dismissButton = { AnimeCancelButton(onDismiss) },
    )
}

@Composable
private fun InfoField(tag: String, label: String, value: String, error: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        label = { Text(label) },
        trailingIcon = if (value.isNotEmpty()) {
            {
                IconButton(onClick = { onChange("") }) {
                    Icon(Icons.Outlined.Clear, stringResource(MR.strings.action_reset))
                }
            }
        } else {
            null
        },
        modifier = Modifier.fillMaxWidth().testTag("anime.info.$tag"),
        isError = error,
    )
}

@Composable
internal fun animeStatus(status: Long) = stringResource(
    when (status.toInt()) {
        SAnime.ONGOING -> MR.strings.ongoing
        SAnime.COMPLETED -> MR.strings.completed
        SAnime.LICENSED -> MR.strings.licensed
        SAnime.PUBLISHING_FINISHED -> MR.strings.publishing_finished
        SAnime.CANCELLED -> MR.strings.cancelled
        SAnime.ON_HIATUS -> MR.strings.on_hiatus
        else -> MR.strings.unknown_status
    },
)

@Composable
internal fun AnimeNotesDialog(anime: Anime, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var notes by rememberSaveable(anime.id) { mutableStateOf(anime.notes) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(MR.strings.action_edit_notes)) },
        text = {
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 144.dp).testTag("anime.notes.input"),
                placeholder = { Text(stringResource(MR.strings.notes_placeholder)) },
                maxLines = 12,
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(notes) }, modifier = Modifier.testTag("anime.notes.save")) {
                Text(stringResource(MR.strings.action_save))
            }
        },
        dismissButton = { AnimeCancelButton(onDismiss) },
    )
}
