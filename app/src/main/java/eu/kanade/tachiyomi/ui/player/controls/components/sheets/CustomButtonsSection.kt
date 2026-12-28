package eu.kanade.tachiyomi.ui.player.controls.components.sheets

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.player.PlayerButtons
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.launch
import tachiyomi.anime.domain.custombuttons.model.CustomButton
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun CustomButtonsSection(
    buttons: ImmutableList<CustomButton>,
    editor: PlayerButtons,
    onRun: (CustomButton) -> Unit,
    onLongPress: (CustomButton) -> Unit,
) {
    var draft by remember { mutableStateOf<CustomButton?>(null) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(AYMR.strings.player_sheets_custom_buttons_title))
        Spacer(Modifier.weight(1f))
        IconButton(onClick = { draft = CustomButton(-1, "", false, 0, "", "", "") }) {
            Icon(Icons.Default.Add, stringResource(AYMR.strings.pref_player_custom_button_add))
        }
    }
    if (error) Text(stringResource(MR.strings.unknown_error), color = MaterialTheme.colorScheme.error)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        buttons.forEach { button ->
            key(button.id) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { scope.launch { error = !editor.togglePrimary(button) } }) {
                            Icon(
                                if (button.isFavorite) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                stringResource(AYMR.strings.player_sheets_delay_set_as_default),
                                tint = if (button.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = button.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 170.dp)
                                .combinedClickable(onClick = { onRun(button) }, onLongClick = { onLongPress(button) })
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                        )
                        IconButton(onClick = { draft = button }) {
                            Icon(Icons.Default.Edit, stringResource(AYMR.strings.pref_player_custom_button_edit))
                        }
                    }
                }
            }
        }
    }
    draft?.let { button ->
        ButtonEditor(
            original = button,
            duplicateName = { name -> buttons.any { it.id != button.id && it.name.equals(name.trim(), true) } },
            onSave = editor::save,
            onDelete = editor::delete,
            onDismiss = { draft = null },
        )
    }
}

@Composable
private fun ButtonEditor(
    original: CustomButton,
    duplicateName: (String) -> Boolean,
    onSave: suspend (CustomButton) -> Boolean,
    onDelete: suspend (CustomButton) -> Boolean,
    onDismiss: () -> Unit,
) {
    var draft by remember(original) { mutableStateOf(original) }
    var delete by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val duplicate = duplicateName(draft.name)
    val scope = rememberCoroutineScope()
    val title = when {
        delete -> AYMR.strings.pref_player_custom_button_delete
        original.id < 0 -> AYMR.strings.pref_player_custom_button_add
        else -> AYMR.strings.pref_player_custom_button_edit
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (delete) {
                    Text(stringResource(AYMR.strings.pref_player_custom_button_delete_confirm, original.name))
                } else {
                    OutlinedTextField(
                        value = draft.name,
                        onValueChange = { draft = draft.copy(name = it) },
                        label = { Text(stringResource(AYMR.strings.pref_player_custom_button_title)) },
                        singleLine = true,
                        isError = duplicate,
                    )
                    if (duplicate) {
                        Text(
                            stringResource(AYMR.strings.pref_player_custom_button_error_exists),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    LuaField(stringResource(AYMR.strings.pref_player_custom_button_content), draft.content) {
                        draft = draft.copy(content = it)
                    }
                    LuaField(stringResource(AYMR.strings.pref_player_custom_button_content_long), draft.longPressContent) {
                        draft = draft.copy(longPressContent = it)
                    }
                    LuaField(stringResource(AYMR.strings.pref_player_custom_button_startup), draft.onStartup) {
                        draft = draft.copy(onStartup = it)
                    }
                    if (original.id >= 0) {
                        TextButton(onClick = { delete = true }, enabled = !busy) {
                            Text(stringResource(MR.strings.action_delete), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                if (failed) Text(stringResource(MR.strings.unknown_error), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && (delete || (!duplicate && draft.name.isNotBlank() && draft.content.isNotBlank())),
                onClick = {
                    busy = true
                    scope.launch {
                        val success = if (delete) onDelete(original) else onSave(draft)
                        busy = false
                        failed = !success
                        if (success) onDismiss()
                    }
                },
            ) {
                Text(stringResource(if (delete) MR.strings.action_delete else MR.strings.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = { if (delete) delete = false else onDismiss() }, enabled = !busy) {
                Text(stringResource(MR.strings.action_cancel))
            }
        },
    )
}

@Composable
private fun LuaField(label: String, value: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = { Text("mp.command('seek 85')") },
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        minLines = 2,
        maxLines = 8,
    )
}
