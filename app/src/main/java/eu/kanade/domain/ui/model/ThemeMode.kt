package eu.kanade.domain.ui.model

import android.app.UiModeManager
import androidx.appcompat.app.AppCompatDelegate

enum class ThemeMode {
    LIGHT,
    DARK,
    SYSTEM,
}

internal fun ThemeMode.applyNightMode(
    setApplicationNightMode: ((Int) -> Unit)?,
    setDefaultNightMode: (Int) -> Unit = AppCompatDelegate::setDefaultNightMode,
) {
    // Android 12+ uses the persisted mode to draw the next splash before our process starts.
    setApplicationNightMode?.invoke(
        when (this) {
            ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
            ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
            ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
        },
    )
    setDefaultNightMode(
        when (this) {
            ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            ThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
            ThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        },
    )
}
