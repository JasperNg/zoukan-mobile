package eu.kanade.tachiyomi.e2e.player

import android.content.Intent
import android.view.KeyEvent
import android.view.ViewGroup
import androidx.core.view.descendants
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import animiru.feature.mpvfiles.MpvConfig
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.e2e.features.FeatureHttpServer
import eu.kanade.tachiyomi.e2e.features.LocalMediaE2ETest
import eu.kanade.tachiyomi.ui.player.AniyomiMPVView
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.ui.player.PlayerOrientation
import eu.kanade.tachiyomi.ui.player.VideoAspect
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import `is`.xyz.mpv.MPV
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

/** LocalMediaE2ETest skips onboarding before MainActivity starts and restores preferences after it closes. */
internal abstract class PlayerDeviceFixture : LocalMediaE2ETest() {
    private var server: FeatureHttpServer? = null
    private var restoreConfig: (() -> Unit)? = null

    protected fun loopback(): FeatureHttpServer {
        check(server == null)
        val http = FeatureHttpServer()
        server = http
        http.start()
        return http
    }

    protected fun preparePlayer(userFiles: Boolean = false, config: String = "") {
        tag("nav_library")
        useLocalStorage()
        setForTest(Injekt.get<BasePreferences>().incognitoMode, true)
        with(Injekt.get<PlayerPreferences>()) {
            setForTest(defaultPlayerOrientationType(), PlayerOrientation.Portrait)
            setForTest(playerSpeed(), 1f)
            setForTest(aspectState(), VideoAspect.Fit)
            setForTest(hideControls(), false)
            setForTest(playerTimeToDisappear(), 120_000)
            setForTest(reduceMotion(), true)
            setForTest(rememberPlayerBrightness(), false)
            setForTest(rememberPlayerVolume(), false)
            setForTest(autoplayEnabled(), false)
            setForTest(aniSkipEnabled(), false)
            setForTest(enableSkipIntro(), false)
            setForTest(enablePip(), true)
            setForTest(pipOnExit(), false)
            setForTest(switchOnFailure(), true)
            setForTest(alwaysUseExternalPlayer(), false)
        }
        with(Injekt.get<AdvancedPlayerPreferences>()) {
            setForTest(mpvUserFiles(), userFiles)
            setForTest(mpvConf(), config)
            setForTest(mpvInput(), "")
            setForTest(playerStatisticsPage(), 0)
        }
        // prepare() can remove old mirrored scripts and fonts as well as overwrite mpv.conf.
        val directory = MpvConfig.directory(context.filesDir, userFiles)
        val backup = File(context.filesDir, "original-mpv-$unique")
        check(restoreConfig == null && !backup.exists())
        if (directory.exists()) check(directory.renameTo(backup))
        restoreConfig = {
            check(directory.deleteRecursively())
            if (backup.exists()) check(backup.renameTo(directory))
        }
    }

    @After
    fun releasePlayerFilesAndServer() {
        try {
            server?.let {
                it.stop()
                it.assertHealthy()
            }
        } finally {
            restoreConfig?.invoke()
        }
    }

    protected fun withPlayback(
        intent: Intent,
        width: Int,
        height: Int,
        block: LivePlayer.() -> Unit,
    ) {
        lateinit var player: LivePlayer
        withMediaActivity<PlayerActivity>(intent) { activity ->
            player = awaitPlayback(activity, width, height)
            player.block()
        }
        player.assertReleased()
    }

    protected fun playFromUi(width: Int, height: Int, click: () -> Unit, block: LivePlayer.() -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val monitor = instrumentation.addMonitor(PlayerActivity::class.java.name, null, false)
        val main = compose.activity
        lateinit var player: LivePlayer
        try {
            click()
            val activity = checkNotNull(monitor.waitForActivityWithTimeout(20_000) as? PlayerActivity) {
                "Episode click did not start the internal player"
            }
            try {
                player = awaitPlayback(activity, width, height)
                player.block()
            } finally {
                compose.runOnUiThread { activity.finish() }
                await("return from player to episode list") {
                    compose.runOnUiThread {
                        activity.lifecycle.currentState == Lifecycle.State.DESTROYED &&
                            main.lifecycle.currentState == Lifecycle.State.RESUMED
                    }
                }
            }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
        player.assertReleased()
    }

    private fun awaitPlayback(activity: PlayerActivity, width: Int, height: Int): LivePlayer {
        lateinit var view: AniyomiMPVView
        await("MPV decoding ${width}x$height video on a live surface", 45_000) {
            compose.runOnUiThread {
                check(!activity.isFinishing) { "Player closed before decoding video" }
                val content = activity.findViewById<ViewGroup>(android.R.id.content)
                val surface = content.descendants.filterIsInstance<AniyomiMPVView>().singleOrNull()
                    ?: return@runOnUiThread false
                val engine = surface.mpv ?: return@runOnUiThread false
                view = surface
                activity.active && surface.holder.surface.isValid && engine.isInitialized &&
                    engine.getPropertyInt("video-params/w") == width &&
                    engine.getPropertyInt("video-params/h") == height &&
                    engine.getPropertyBoolean("pause") == false && (engine.getPropertyDouble("time-pos") ?: 0.0) > 0.15
            }
        }
        return LivePlayer(activity, view)
    }

    /** Query the view-owned handle on the main thread so destruction cannot race a native read. */
    protected inner class LivePlayer(val activity: PlayerActivity, private val view: AniyomiMPVView) {
        fun <T> mpv(action: MPV.() -> T): T = compose.runOnUiThread {
            check(activity.active && !view.isExiting) { "Player closed during playback" }
            checkNotNull(view.mpv).action()
        }

        fun expect(description: String, condition: MPV.() -> Boolean) {
            await(description) { mpv(condition) }
        }

        fun position() = mpv { checkNotNull(getPropertyDouble("time-pos")) }

        fun assertReleased() {
            assertTrue(view.isExiting)
            assertNull(view.mpv)
        }

        fun press(key: Int) {
            compose.runOnUiThread {
                assertTrue(activity.onKeyDown(key, KeyEvent(KeyEvent.ACTION_DOWN, key)))
            }
        }
    }
}
