package eu.kanade.presentation.theme

import android.content.Context
import androidx.compose.ui.graphics.Color
import eu.kanade.domain.ui.model.AppTheme
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import org.junit.jupiter.api.Test

class LaunchSurfaceTest {
    private val context = mockk<Context>()

    @Test
    fun `the default surface follows night mode and AMOLED only overrides dark`() {
        surface(AppTheme.DEFAULT, dark = false, amoled = false) shouldBe Color(0xFFFEF7FF)
        surface(AppTheme.DEFAULT, dark = false, amoled = true) shouldBe Color(0xFFFEF7FF)
        surface(AppTheme.DEFAULT, dark = true, amoled = false) shouldBe Color(0xFF141218)
        surface(AppTheme.DEFAULT, dark = true, amoled = true) shouldBe Color.Black
    }

    @Test
    fun `launch and unlock use the selected palette even when it differs from the default`() {
        surface(AppTheme.CATPPUCCIN, dark = false, amoled = false) shouldBe Color(0xFFE6E9EF)
        surface(AppTheme.CATPPUCCIN, dark = true, amoled = false) shouldBe Color(0xFF181825)
        surface(AppTheme.CATPPUCCIN, dark = true, amoled = true) shouldBe Color.Black
    }

    private fun surface(theme: AppTheme, dark: Boolean, amoled: Boolean) =
        getThemeColorScheme(context, theme, dark, amoled).surface
}
