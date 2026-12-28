package eu.kanade.presentation.anime.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import tachiyomi.core.common.preference.TriState
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.SortItem
import tachiyomi.presentation.core.components.TriStateItem
import tachiyomi.presentation.core.i18n.stringResource

/** The shared settings rows do not take a Modifier. Keep the action on the tagged accessibility node. */
@Composable
internal fun AnimeFilterSetting(
    tag: String,
    label: String,
    state: TriState,
    enabled: Boolean,
    onChange: (TriState) -> Unit,
) {
    val description = when (state) {
        TriState.DISABLED -> label
        TriState.ENABLED_IS -> stringResource(MR.strings.include, label)
        TriState.ENABLED_NOT -> stringResource(MR.strings.exclude, label)
    }
    Box(
        Modifier.testTag(tag).clearAndSetSemantics {
            role = Role.Checkbox
            contentDescription = description
            toggleableState = when (state) {
                TriState.DISABLED -> ToggleableState.Off
                TriState.ENABLED_IS -> ToggleableState.On
                TriState.ENABLED_NOT -> ToggleableState.Indeterminate
            }
            if (enabled) {
                onClick {
                    onChange(
                        when (state) {
                            TriState.DISABLED -> TriState.ENABLED_IS
                            TriState.ENABLED_IS -> TriState.ENABLED_NOT
                            TriState.ENABLED_NOT -> TriState.DISABLED
                        },
                    )
                    true
                }
            } else {
                disabled()
            }
        },
    ) {
        TriStateItem(label, state, enabled, onChange)
    }
}

@Composable
internal fun AnimeSortSetting(tag: String, label: String, descending: Boolean?, sort: () -> Unit) {
    Box(
        Modifier.testTag(tag).clearAndSetSemantics {
            role = Role.Button
            contentDescription = label
            selected = descending != null
            onClick {
                sort()
                true
            }
        },
    ) {
        SortItem(label, descending, sort)
    }
}
