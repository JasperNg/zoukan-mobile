@file:Suppress("ktlint:standard:package-name")

package `is`.xyz.mpv

import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.memory.MemoryCache
import eu.kanade.tachiyomi.ui.player.configuredOptionNames
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import io.mockk.verifySequence
import org.junit.jupiter.api.Test
import tachiyomi.core.common.util.system.MemoryTier

class MPVViewTest {
    @Test
    fun `both MPV demuxer options use the detected memory tier in bytes`() {
        val context = mockk<Context>()
        val budgets = mapOf(
            MemoryTier.LOW to (24 to 12),
            MemoryTier.RAM_12GB to (48 to 24),
            MemoryTier.HIGH to (64 to 32),
        )
        mockkObject(MemoryTier.Companion) {
            for ((tier, budget) in budgets) {
                // Only substitute Android's physical RAM detection. Keep both real budget functions.
                every { MemoryTier.from(context) } returns tier
                val options = mutableMapOf<String, String>()
                configureDemuxer(context) { name, value -> options[name] = value }
                options shouldBe mapOf(
                    "demuxer-max-bytes" to (budget.first * 1024 * 1024).toString(),
                    "demuxer-max-back-bytes" to (budget.second * 1024 * 1024).toString(),
                )
            }
        }
    }

    @Test
    fun `explicit options in mpv conf take precedence over defaults`() {
        val config = """
            # demuxer-max-back-bytes=99
            demuxer-max-bytes = 123
            --no-tls-verify  # specified by the user
        """.trimIndent()
        configuredOptionNames(config) shouldBe setOf("demuxer-max-bytes", "tls-verify")
    }

    @OptIn(DelicateCoilApi::class)
    @Test
    fun `only limited memory tiers evict Coil images before playback`() {
        val context = mockk<Context>()
        val cache = mockk<MemoryCache>(relaxUnitFun = true)
        val loader = mockk<ImageLoader> { every { memoryCache } returns cache }
        SingletonImageLoader.setUnsafe(loader)
        try {
            mockkObject(MemoryTier.Companion) {
                every { MemoryTier.from(context) } returns MemoryTier.HIGH
                prepareMemoryForPlayback(context)
                verify(exactly = 0) { cache.clear() }
                every { MemoryTier.from(context) } returns MemoryTier.RAM_12GB
                prepareMemoryForPlayback(context)
                verify(exactly = 1) { cache.clear() }
                every { MemoryTier.from(context) } returns MemoryTier.LOW
                prepareMemoryForPlayback(context)
                verify(exactly = 2) { cache.clear() }
            }
        } finally {
            SingletonImageLoader.reset()
        }
    }

    @Test
    fun `destroy removes both observers before closing native playback exactly once`() {
        val player = mockk<MPV>(relaxUnitFun = true) { every { isInitialized } returns true }
        val events = mockk<MPV.EventObserver>()
        val logs = mockk<MPV.LogObserver>()
        val session = MpvSession(player, events, logs, owned = true)
        session.observe()
        session.release(destroy = true)
        session.release(destroy = false)
        verifySequence {
            player.addObserver(events)
            player.addLogObserver(logs)
            player.removeObserver(events)
            player.removeLogObserver(logs)
            player.isInitialized
            player.close()
        }
    }

    @Test
    fun `native playback still closes if detaching the surface fails`() {
        val player = mockk<MPV>(relaxUnitFun = true) { every { isInitialized } returns true }
        val session = MpvSession(player, null, null, owned = true)
        val failure = IllegalStateException("surface lost")
        val result = runCatching { session.release(destroy = false) { throw failure } }
        result.exceptionOrNull() shouldBe failure
        verify(exactly = 1) { player.close() }
    }

    @Test
    fun `detaching a retained player drops view observers without ending playback`() {
        val player = mockk<MPV>(relaxUnitFun = true)
        val events = mockk<MPV.EventObserver>()
        val session = MpvSession(player, events, null, owned = false)
        session.observe()
        session.release(destroy = false)
        verifySequence {
            player.addObserver(events)
            player.removeObserver(events)
        }
    }
}
