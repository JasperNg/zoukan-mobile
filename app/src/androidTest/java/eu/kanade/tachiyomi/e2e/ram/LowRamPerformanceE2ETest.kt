package eu.kanade.tachiyomi.e2e.ram

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.util.Log
import androidx.core.view.allViews
import androidx.lifecycle.Lifecycle
import androidx.test.annotation.UiThreadTest
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import animiru.feature.mpvfiles.MpvConfig
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.memory.MemoryCache
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.App
import eu.kanade.tachiyomi.ui.player.AniyomiMPVView
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import eu.kanade.tachiyomi.util.storage.getUriCompat
import `is`.xyz.mpv.configureDemuxer
import `is`.xyz.mpv.prepareMemoryForPlayback
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.core.common.util.system.MemoryTier
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

@RunWith(AndroidJUnit4::class)
class LowRamPerformanceE2ETest {
    private val app = ApplicationProvider.getApplicationContext<App>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val cache get() = checkNotNull(SingletonImageLoader.get(app).memoryCache)
    private val key = MemoryCache.Key("e2e-low-ram-bitmap")
    private val createdFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        Injekt.get<BasePreferences>().shownOnboardingFlow.set(true)
        cache.remove(key)
    }

    @After
    fun tearDown() {
        cache.remove(key)
        createdFiles.forEach { check(!it.exists() || it.delete()) { "Could not delete $it" } }
    }

    @Test
    fun deviceTierBoundsCoilAndMpvBudgets() {
        val info = ActivityManager.MemoryInfo()
        app.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        assertTrue("Run on the low-RAM or 12 GB AVD, totalMem=${info.totalMem}", info.totalMem in 1..12288 * MIB)
        val low = info.totalMem <= 4096 * MIB
        assertEquals(if (low) MemoryTier.LOW else MemoryTier.RAM_12GB, MemoryTier.from(app))

        val coilCap = if (low) 32 * MIB else 96 * MIB
        val budget = MemoryTier.coilMemoryCacheMaxBytes(app)
        assertTrue("Coil budget is $budget bytes", budget in 1..coilCap)
        assertTrue(budget <= (Runtime.getRuntime().maxMemory() * 0.15).toLong())
        assertEquals(budget, cache.maxSize)

        val forward = MemoryTier.mpvDemuxerMaxBytes(app)
        val back = MemoryTier.mpvDemuxerMaxBackBytes(app)
        val demuxerCap = if (low) 24 * MIB else 48 * MIB
        assertTrue("MPV forward buffer is $forward bytes", forward in 1..demuxerCap)
        assertTrue("MPV back buffer is $back bytes", back in 1..demuxerCap / 2)
        val options = mutableMapOf<String, String>()
        configureDemuxer(app) { name, value -> options[name] = value }
        assertEquals(forward.toString(), options["demuxer-max-bytes"])
        assertEquals(back.toString(), options["demuxer-max-back-bytes"])
    }

    @Suppress("DEPRECATION")
    @UiThreadTest
    @Test
    fun runningModerateTrimEvictsCoilBitmap() {
        assertEviction { app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) }
    }

    @UiThreadTest
    @Test
    fun preparingMpvPlaybackEvictsCoilBitmap() {
        assertEviction { prepareMemoryForPlayback(app) }
    }

    private fun assertEviction(evict: () -> Unit) {
        val bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        cache[key] = MemoryCache.Value(bitmap.asImage())
        assertNotNull(cache[key])
        assertTrue(cache.size >= bitmap.byteCount)
        evict()
        assertEquals(0L, cache.size)
        assertNull(cache[key])
    }

    @Test
    fun repeatedPlayerLaunchAndDestructionLeaveHeapHeadroom() {
        val video = File.createTempFile("e2e-player-", ".y4m", app.cacheDir).also { createdFiles += it }
        // A first player launch installs these app-private files. Leave existing installs alone.
        val directory = MpvConfig.directory(app.filesDir, Injekt.get<AdvancedPlayerPreferences>().mpvUserFiles().get())
        createdFiles += listOf(
            "cacert.pem",
            "mpv.conf",
            "input.conf",
            "fonts.conf",
            "scripts/aniyomi.lua",
            "scripts/zoukan_buttons.lua",
        ).map { directory.resolve(it) }.filterNot { it.exists() }

        // Ten seconds of 16x16 YUV420 video. No network, library, history or tracker state.
        video.outputStream().buffered().use { out ->
            out.write("YUV4MPEG2 W16 H16 F5:1 Ip A1:1 C420jpeg\n".toByteArray())
            val frame = ByteArray(16 * 16 * 3 / 2) { 128.toByte() }
            repeat(50) {
                out.write("FRAME\n".toByteArray())
                out.write(frame)
            }
        }

        repeat(5) { cycle ->
            val intent = PlayerActivity.newFileIntent(app, video.getUriCompat(app), "Memory test")
            ActivityScenario.launch<PlayerActivity>(intent).use { scenario ->
                val player = awaitVideo(scenario)
                assertHeapHeadroom("playing", cycle)
                scenario.moveToState(Lifecycle.State.DESTROYED)
                assertEquals(Lifecycle.State.DESTROYED, scenario.state)
                assertTrue(player.isExiting)
                assertNull(player.mpv)
            }
            instrumentation.waitForIdleSync()
            assertHeapHeadroom("destroyed", cycle)
        }
    }

    // Launch returns before MPV preparation finishes. Wait for a decoded video before measuring.
    private fun awaitVideo(scenario: ActivityScenario<PlayerActivity>) = runBlocking {
        withTimeout(30_000) {
            var ready: AniyomiMPVView? = null
            while (ready == null) {
                scenario.onActivity { activity ->
                    val view = activity.window.decorView.allViews.filterIsInstance<AniyomiMPVView>().firstOrNull()
                    if (activity.active && (view?.getVideoOutAspect() ?: 0.0) > 0.0) ready = view
                }
                if (ready == null) delay(50)
            }
            checkNotNull(ready)
        }
    }

    private fun assertHeapHeadroom(phase: String, cycle: Int) {
        val runtime = Runtime.getRuntime()
        val used = runtime.totalMemory() - runtime.freeMemory()
        val max = runtime.maxMemory()
        Log.i("ZoukanMemoryE2E", "Cycle ${cycle + 1} $phase used=$used max=$max bytes")
        assertTrue("Cycle ${cycle + 1} $phase used $used of $max bytes", used < max * 3 / 4)
    }

    private companion object {
        const val MIB = 1024L * 1024
    }
}
