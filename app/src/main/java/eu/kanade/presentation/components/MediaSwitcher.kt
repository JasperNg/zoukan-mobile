package eu.kanade.presentation.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tachiyomi.core.common.preference.Preference
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

/** Keep independent scroll positions and only compose the active library's content. */
@Composable
internal fun MediaSwitcher(
    tab: String,
    preference: Preference<Boolean>,
    content: @Composable (anime: Boolean, switcher: @Composable () -> Unit) -> Unit,
) {
    val anime by preference.collectAsState()
    val holder = rememberSaveableStateHolder()
    holder.SaveableStateProvider(if (anime) "anime" else "manga") {
        content(anime) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                SingleChoiceSegmentedButtonRow(Modifier.widthIn(max = 264.dp).fillMaxWidth()) {
                    for (index in 0..1) {
                        val isAnime = index == 1
                        val label = if (isAnime) AYMR.strings.label_anime else AYMR.strings.label_manga
                        SegmentedButton(
                            modifier = Modifier.testTag(if (isAnime) "${tab}_anime" else "${tab}_manga"),
                            selected = anime == isAnime,
                            onClick = { preference.set(isAnime) },
                            shape = SegmentedButtonDefaults.itemShape(index, count = 2),
                            contentPadding = PaddingValues(horizontal = 6.dp),
                            icon = {},
                        ) {
                            Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
