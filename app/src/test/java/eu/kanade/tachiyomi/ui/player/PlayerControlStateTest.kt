package eu.kanade.tachiyomi.ui.player

import eu.kanade.tachiyomi.ui.player.controls.PlayerControlState
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PlayerControlStateTest {
    private val state = PlayerControlState(
        visible = true,
        locked = false,
        loading = false,
        showSeekOnGesture = false,
        episodeCount = 3,
        episodeIndex = 1,
        online = true,
        supportsPip = true,
        introSeconds = 85,
        chapterAction = null,
    )

    @Test
    fun `local playback exposes player actions without a remote destination or queue controls`() {
        val local = state.copy(episodeCount = 0, episodeIndex = -1, online = false)
        local.showButtons shouldBe true
        local.showSeekBar shouldBe true
        local.showQuality shouldBe false
        local.showEpisodeList shouldBe false
        local.hasPrevious shouldBe false
        local.hasNext shouldBe false
        local.canEnterPip shouldBe true
        local.skipLabel shouldBe "+85s"
    }

    @Test
    fun `lock hides all playback buttons and seekbar until unlocked`() {
        val locked = state.copy(locked = true, showSeekOnGesture = true)
        locked.showUnlock shouldBe true
        locked.showButtons shouldBe false
        locked.showSeekBar shouldBe false
        locked.copy(visible = false).showUnlock shouldBe false
        state.copy(visible = false, showSeekOnGesture = true).showSeekBar shouldBe true
    }

    @Test
    fun `loading blocks PiP and skip while a chapter action replaces the default skip`() {
        val loading = state.copy(loading = true)
        loading.canEnterPip shouldBe false
        loading.skipLabel shouldBe null
        state.copy(chapterAction = "Skip opening").skipLabel shouldBe "Skip opening"
        state.copy(introSeconds = 0).skipLabel shouldBe null
        state.copy(supportsPip = false).canEnterPip shouldBe false
    }

    @Test
    fun `the seeded intro script and default jump never appear twice`() {
        val seeded = state.copy(primaryHandlesIntro = true)
        seeded.showPrimary shouldBe true
        seeded.skipLabel shouldBe null
        val opening = seeded.copy(chapterAction = "Skip opening")
        opening.showPrimary shouldBe false
        opening.skipLabel shouldBe "Skip opening"
        state.copy(chapterAction = "Skip opening").showPrimary shouldBe true
    }

    @Test
    fun `quality selector and navigation depend on the current episode`() {
        state.showQuality shouldBe true
        state.copy(online = false).showQuality shouldBe false
        state.copy(episodeIndex = 0).hasPrevious shouldBe false
        state.copy(episodeIndex = 2).hasNext shouldBe false
        state.copy(episodeIndex = -1).hasNext shouldBe false
    }
}
