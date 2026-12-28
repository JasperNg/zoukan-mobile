package eu.kanade.tachiyomi.ui.player.controls.components.dialogs

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.collections.immutable.toImmutableList
import tachiyomi.presentation.core.components.WheelTextPicker
import java.util.IllegalFormatException

@Composable
fun IntegerPickerDialog(
    defaultValue: Int,
    minValue: Int,
    maxValue: Int,
    step: Int,
    nameFormat: String,
    title: String,
    onChange: (Int) -> Unit,
    onDismissRequest: () -> Unit,
) {
    val values = remember(minValue, maxValue, step) { (minValue..maxValue step step).toList() }
    val startIndex = values.indexOf(defaultValue).coerceAtLeast(0)
    var newValue by remember(defaultValue, values) { mutableIntStateOf(values[startIndex]) }
    val items = remember(values, nameFormat) {
        values.map { formatPickerValue(nameFormat, it) }.toImmutableList()
    }

    PlayerDialog(
        title = title,
        modifier = Modifier.fillMaxWidth(fraction = 0.5f),
        onConfirmRequest = null,
        onDismissRequest = {
            onChange(newValue)
            onDismissRequest()
        },
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
        ) {
            WheelTextPicker(
                modifier = Modifier.align(Alignment.Center),
                items = items,
                onSelectionChanged = { newValue = values[it] },
                startIndex = startIndex,
            )
        }
    }
}

// User scripts supply this format. Keep widths bounded even if a script accidentally
// uses the picker range as a width and fall back to the number for invalid specifiers.
private val pickerFormat = Regex("""(?:[^%]|%%|%(?:1\$)?[-+ 0]?\d{0,2}[ds])+""")

internal fun formatPickerValue(format: String, value: Int): String {
    if (format.length > 128 || !pickerFormat.matches(format)) return value.toString()
    return try {
        String.format(format, value)
    } catch (_: IllegalFormatException) {
        value.toString()
    }
}
