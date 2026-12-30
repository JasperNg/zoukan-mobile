package eu.kanade.tachiyomi.anime.ui.core

import android.content.Intent
import eu.kanade.tachiyomi.anime.ui.AnimeRoutes
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class AnimePlayerRoutingTest {
    private val preferences = mockk<PlayerPreferences> {
        every { alwaysUseExternalPlayer().get() } returns true
        every { externalPlayerPreference().get() } returns "player"
    }
    private val intent = mockk<Intent> {
        every { component } returns null
        every { `package` } returns "player"
    }

    @Test
    fun `disabled or unconfigured player skips video resolution`() = runBlocking<Unit> {
        var resolved = false
        suspend fun attempt() = AnimeRoutes.tryExternalPlayer(
            preferences,
            resolve = {
                resolved = true
                intent
            },
            canLaunch = { true },
            launch = {},
        )
        every { preferences.alwaysUseExternalPlayer().get() } returns false
        attempt() shouldBe false
        every { preferences.alwaysUseExternalPlayer().get() } returns true
        every { preferences.externalPlayerPreference().get() } returns ""
        attempt() shouldBe false
        resolved shouldBe false
    }

    @Test
    fun `configured and available app receives playback`() = runBlocking<Unit> {
        val launches = mutableListOf<Intent>()
        AnimeRoutes.tryExternalPlayer(preferences, { intent }, { true }, launches::add) shouldBe true
        launches shouldBe listOf(intent)
    }

    @Test
    fun `an explicit component for the selected package also receives playback`() = runBlocking<Unit> {
        every { intent.component } returns mockk { every { packageName } returns "player" }
        every { intent.`package` } returns null
        AnimeRoutes.tryExternalPlayer(preferences, { intent }, { true }, {}) shouldBe true
    }

    @Test
    fun `missing video unresolved target and implicit intents fall back without a chooser`() = runBlocking<Unit> {
        var launched = false
        suspend fun attempt(video: Intent?, available: Boolean) =
            AnimeRoutes.tryExternalPlayer(preferences, { video }, { available }) { launched = true }
        attempt(null, true) shouldBe false
        attempt(intent, false) shouldBe false
        every { intent.`package` } returns null
        attempt(intent, true) shouldBe false
        every { intent.`package` } returns "other"
        attempt(intent, true) shouldBe false
        launched shouldBe false
    }

    @Test
    fun `launch failure falls back but cancellation stops routing`() {
        runBlocking {
            AnimeRoutes.tryExternalPlayer(preferences, { intent }, { true }) { throw SecurityException() } shouldBe false
        }
        assertThrows<CancellationException> {
            runBlocking { AnimeRoutes.tryExternalPlayer(preferences, { throw CancellationException() }, { true }, {}) }
        }
    }
}
