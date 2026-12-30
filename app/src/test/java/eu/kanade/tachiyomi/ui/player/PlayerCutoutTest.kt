package eu.kanade.tachiyomi.ui.player

import android.content.res.Configuration.ORIENTATION_LANDSCAPE
import android.content.res.Configuration.ORIENTATION_PORTRAIT
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PlayerCutoutTest {
    @Test
    fun `portrait protects the video even in fullscreen`() {
        shouldAvoidPlayerCutout(ORIENTATION_PORTRAIT, fullscreen = true, inPip = false) shouldBe true
        shouldAvoidPlayerCutout(ORIENTATION_PORTRAIT, fullscreen = false, inPip = false) shouldBe true
    }

    @Test
    fun `landscape uses the cutout area only in fullscreen`() {
        shouldAvoidPlayerCutout(ORIENTATION_LANDSCAPE, fullscreen = true, inPip = false) shouldBe false
        shouldAvoidPlayerCutout(ORIENTATION_LANDSCAPE, fullscreen = false, inPip = false) shouldBe true
    }

    @Test
    fun `picture in picture never reserves space for a display cutout`() {
        for (orientation in listOf(ORIENTATION_PORTRAIT, ORIENTATION_LANDSCAPE)) {
            shouldAvoidPlayerCutout(orientation, fullscreen = true, inPip = true) shouldBe false
            shouldAvoidPlayerCutout(orientation, fullscreen = false, inPip = true) shouldBe false
        }
    }
}
