package eu.kanade.presentation.theme

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.materialkolor.PaletteStyle
import eu.kanade.domain.ui.model.AppTheme
import eu.kanade.domain.ui.model.ThemeMode
import eu.kanade.presentation.theme.colorscheme.CustomColorScheme
import eu.kanade.presentation.theme.colorscheme.MonetCompatColorScheme
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.base.delegate.ThemingDelegate
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import org.junit.jupiter.api.Test

class PopupThemeTest {
    private val context = mockk<Context>()

    @Test
    fun `forced modes take precedence and system follows the activity configuration`() {
        for (systemDark in listOf(false, true)) {
            ThemeMode.LIGHT.isDark(systemDark) shouldBe false
            ThemeMode.DARK.isDark(systemDark) shouldBe true
            ThemeMode.SYSTEM.isDark(systemDark) shouldBe systemDark
        }
    }

    @Test
    fun `each selectable theme has a distinct XML style and AMOLED is applied last`() {
        val themes = AppTheme.entries.filter { it.titleRes != null }
        val styles = themes.map { ThemingDelegate.getThemeResIds(it, false).single() }
        styles.distinct().size shouldBe themes.size
        themes.zip(styles).forEach { (theme, style) ->
            ThemingDelegate.getThemeResIds(theme, true) shouldBe listOf(style, R.style.ThemeOverlay_Tachiyomi_Amoled)
        }
        ThemingDelegate.getThemeResIds(AppTheme.LAVENDER, false).single() shouldBe R.style.Theme_Tachiyomi_Lavender
        ThemingDelegate.getThemeResIds(AppTheme.CUSTOM, false).single() shouldBe R.style.Theme_Tachiyomi_Custom
        ThemingDelegate.getThemeResIds(AppTheme.DARK_BLUE, false).single() shouldBe R.style.Theme_Tachiyomi
    }

    @Test
    fun `dialog and menu containers retain the chosen palette in both modes`() {
        val light = getThemeColorScheme(context, AppTheme.LAVENDER, isDark = false, isAmoled = true)
        light.surfaceContainerHigh shouldBe Color(0xFFEADCFD)
        light.surfaceContainer shouldBe Color(0xFFE4D5F8)
        val dark = getThemeColorScheme(context, AppTheme.LAVENDER, isDark = true, isAmoled = false)
        dark.surfaceContainerHigh shouldBe Color(0xFF241F41)
        dark.surfaceContainer shouldBe Color(0xFF1D193B)
    }

    @Test
    fun `all bundled palettes keep text readable on sheets menus and dialogs`() {
        AppTheme.entries.filter { it.titleRes != null && it != AppTheme.CUSTOM && it != AppTheme.MONET }
            .forEach { theme ->
                for (dark in listOf(false, true)) {
                    val scheme = getThemeColorScheme(context, theme, dark, isAmoled = false)
                    scheme.checkPopupContrast()
                    val amoled = getThemeColorScheme(context, theme, dark, isAmoled = true)
                    if (dark) {
                        amoled.checkAmoled(scheme)
                    } else {
                        amoled.surfaceContainerHigh shouldBe scheme.surfaceContainerHigh
                        amoled.surfaceContainer shouldBe scheme.surfaceContainer
                    }
                }
            }
    }

    @Test
    fun `user seed and wallpaper palettes use the same AMOLED levels without losing accents`() {
        val seed = Color(0xFF3567BF)
        for (palette in listOf(CustomColorScheme(seed, PaletteStyle.TonalSpot), MonetCompatColorScheme(seed))) {
            palette.getColorScheme(isDark = false, isAmoled = true) shouldBe palette.lightScheme
            palette.lightScheme.checkPopupContrast()
            palette.darkScheme.checkPopupContrast()
            palette.getColorScheme(isDark = true, isAmoled = true).checkAmoled(palette.darkScheme)
        }
    }

    private fun ColorScheme.checkAmoled(original: ColorScheme) {
        surface shouldBe Color.Black
        surfaceContainerLow shouldBe Color(0xFF0C0C0C)
        surfaceContainer shouldBe Color(0xFF0C0C0C)
        surfaceContainerHigh shouldBe Color(0xFF131313)
        surfaceContainerHighest shouldBe Color(0xFF1B1B1B)
        primary shouldBe original.primary
        checkPopupContrast()
    }

    private fun ColorScheme.checkPopupContrast() {
        for (background in listOf(surfaceContainerLow, surfaceContainer, surfaceContainerHigh)) {
            for (foreground in listOf(onSurface, onSurfaceVariant)) {
                val a = foreground.compositeOver(background).luminance()
                val b = background.luminance()
                val contrast = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
                check(contrast >= 4.5f) { "Insufficient contrast $contrast for $foreground on $background" }
            }
        }
    }
}
