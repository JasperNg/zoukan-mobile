package eu.kanade.domain.ui.model

import android.app.UiModeManager
import androidx.appcompat.app.AppCompatDelegate
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ThemeModeTest {
    @Test
    fun `switching from forced modes back to system clears both overrides`() {
        val platform = mutableListOf<Int>()
        val compat = mutableListOf<Int>()
        listOf(ThemeMode.LIGHT, ThemeMode.DARK, ThemeMode.SYSTEM).forEach { mode ->
            mode.applyNightMode(platform::add, compat::add)
        }

        platform shouldBe listOf(
            UiModeManager.MODE_NIGHT_NO,
            UiModeManager.MODE_NIGHT_YES,
            UiModeManager.MODE_NIGHT_AUTO,
        )
        compat shouldBe listOf(
            AppCompatDelegate.MODE_NIGHT_NO,
            AppCompatDelegate.MODE_NIGHT_YES,
            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
        )
    }

    @Test
    fun `AppCompat applies every selection without an Android 12 platform setter`() {
        val compat = mutableListOf<Int>()
        listOf(ThemeMode.SYSTEM, ThemeMode.DARK, ThemeMode.LIGHT).forEach { mode ->
            mode.applyNightMode(null, compat::add)
        }

        compat shouldBe listOf(
            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
            AppCompatDelegate.MODE_NIGHT_YES,
            AppCompatDelegate.MODE_NIGHT_NO,
        )
    }
}
