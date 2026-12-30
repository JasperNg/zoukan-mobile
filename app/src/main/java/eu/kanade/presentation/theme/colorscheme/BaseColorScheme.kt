package eu.kanade.presentation.theme.colorscheme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color

internal abstract class BaseColorScheme {

    abstract val darkScheme: ColorScheme
    abstract val lightScheme: ColorScheme

    fun getColorScheme(isDark: Boolean, isAmoled: Boolean): ColorScheme = when {
        !isDark -> lightScheme
        isAmoled -> darkScheme.withAmoledSurfaces()
        else -> darkScheme
    }
}

// Keep elevated surfaces distinguishable from the black background, including on dynamic palettes.
internal fun ColorScheme.withAmoledSurfaces(): ColorScheme {
    val container = Color(0xFF0C0C0C)
    return copy(
        background = Color.Black,
        onBackground = Color.White,
        surface = Color.Black,
        onSurface = Color.White,
        surfaceVariant = container,
        surfaceContainerLowest = container,
        surfaceContainerLow = container,
        surfaceContainer = container,
        surfaceContainerHigh = Color(0xFF131313),
        surfaceContainerHighest = Color(0xFF1B1B1B),
    )
}
