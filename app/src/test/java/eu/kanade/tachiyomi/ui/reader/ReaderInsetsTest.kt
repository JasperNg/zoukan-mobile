package eu.kanade.tachiyomi.ui.reader

import androidx.core.view.WindowInsetsCompat
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ReaderInsetsTest {
    @Test
    fun `windowed pages avoid both system bars and the display cutout`() {
        val safeArea = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        for (drawUnderCutout in listOf(false, true)) {
            readerInsetTypes(fullscreen = false, drawUnderCutout = drawUnderCutout) shouldBe safeArea
        }
    }

    @Test
    fun `fullscreen drops the cutout inset only with explicit consent`() {
        readerInsetTypes(fullscreen = true, drawUnderCutout = false) shouldBe WindowInsetsCompat.Type.displayCutout()
        readerInsetTypes(fullscreen = true, drawUnderCutout = true) shouldBe 0
    }
}
