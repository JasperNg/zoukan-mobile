package eu.kanade.presentation.anime.setting

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.core.common.preference.Preference as StoredPreference

private val languageCode = Regex("[a-zA-Z]{2,3}")

internal fun invalidLanguageCode(input: String): String? =
    input.split(',').map(String::trim).firstOrNull { it.isNotEmpty() && !it.matches(languageCode) }

internal fun textSetting(
    preference: StoredPreference<String>,
    title: String,
    dialogSubtitle: String? = null,
    multiline: Boolean = false,
    language: Boolean = false,
    onSaved: () -> Unit = {},
) = Preference.PreferenceItem.CustomPreference(title) {
    val current by preference.collectAsState()
    var editing by rememberSaveable { mutableStateOf(false) }
    TextPreferenceWidget(
        title = title,
        subtitle = if (multiline) dialogSubtitle else current.ifBlank { dialogSubtitle },
        onPreferenceClick = { editing = true },
    )
    if (editing) {
        var draft by rememberSaveable { mutableStateOf(current) }
        val invalid = remember(draft) { if (language) invalidLanguageCode(draft) else null }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(title) },
            text = {
                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = draft,
                    onValueChange = { draft = it },
                    textStyle = if (multiline) {
                        MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
                    } else {
                        MaterialTheme.typography.bodyLarge
                    },
                    singleLine = !multiline,
                    minLines = if (multiline) 6 else 1,
                    maxLines = if (multiline) 14 else 1,
                    isError = invalid != null,
                    supportingText = {
                        if (invalid != null) {
                            Text(stringResource(AYMR.strings.pref_player_subtitle_invalid_lang, invalid))
                        } else if (dialogSubtitle != null) {
                            Text(dialogSubtitle)
                        }
                    },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = invalid == null,
                    onClick = {
                        val value = if (language) {
                            draft.split(',').map(String::trim).filter(String::isNotBlank).joinToString(",")
                        } else {
                            draft
                        }
                        if (value != current) {
                            preference.set(value)
                            onSaved()
                        }
                        editing = false
                    },
                ) { Text(stringResource(MR.strings.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { editing = false }) { Text(stringResource(MR.strings.action_cancel)) }
            },
        )
    }
}
