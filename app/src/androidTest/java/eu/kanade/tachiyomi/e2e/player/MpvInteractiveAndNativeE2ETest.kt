package eu.kanade.tachiyomi.e2e.player

import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.FileObserver
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import animiru.feature.mpvfiles.MpvConfig
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.anime.data.storage.AnimeStorageManager
import eu.kanade.tachiyomi.animesource.model.ChapterType
import eu.kanade.tachiyomi.animesource.model.Hoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.TimeStamp
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.ui.player.SingleActionGesture
import eu.kanade.tachiyomi.ui.player.VideoAspect
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.AudioPreferences
import eu.kanade.tachiyomi.ui.player.settings.GesturePreferences
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import eu.kanade.tachiyomi.ui.player.utils.AniSkipApi
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.anime.domain.custombuttons.interactor.CreateCustomButton
import tachiyomi.anime.domain.custombuttons.interactor.ToggleFavoriteCustomButton
import tachiyomi.anime.domain.custombuttons.model.CustomButtonUpdate
import tachiyomi.anime.domain.custombuttons.repository.CustomButtonRepository
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
internal class MpvInteractiveAndNativeE2ETest : PlayerDeviceFixture() {
    private val clips by lazy {
        File(context.cacheDir, "clips-$unique").also { directory ->
            check(directory.mkdir())
            onCleanup { check(directory.deleteRecursively()) }
        }
    }

    private fun asset(name: String): File {
        val file = clips.resolve(name)
        InstrumentationRegistry.getInstrumentation().context.assets.open("e2e/multitrack/$name").use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        return file
    }

    private fun uri(file: File) = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)

    private fun sample(block: LivePlayer.() -> Unit) {
        val intent = PlayerActivity.newFileIntent(context, uri(asset(SAMPLE)), SAMPLE)
        withPlayback(intent, 320, 180, block)
    }

    private fun libraryIntent(video: Video): Intent {
        val series = runBlocking { seedSeries() }
        return PlayerActivity.newIntent(
            context,
            series.season.id,
            series.episodes.first().id,
            listOf(video).toHosterList(),
        )
    }

    private fun control(description: StringResource) {
        node(hasContentDescription(label(description)) and hasClickAction()).assertIsDisplayed().performClick()
    }

    private fun button(text: String) {
        node(hasText(text, substring = true) and hasClickAction()).assertIsDisplayed().performClick()
    }

    private fun LivePlayer.pause() {
        press(KeyEvent.KEYCODE_SPACE)
        expect("paused clip") { getPropertyBoolean("pause") == true }
    }

    private fun LivePlayer.dismissOverlay() {
        compose.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
        node(hasContentDescription(label(AYMR.strings.action_play))).assertIsDisplayed()
    }

    @Test
    fun playbackControlsPauseSeekSpeedAndAspectModifyLiveMpv() {
        preparePlayer()
        val prefs = Injekt.get<PlayerPreferences>()
        setForTest(prefs.speedPresets(), setOf("1.0", "1.5"))
        with(Injekt.get<GesturePreferences>()) {
            // Both DPAD keys call the same handlers as double-tap. Stay inside this eight-second clip.
            setForTest(skipLengthPreference(), 3)
            setForTest(leftDoubleTapGesture(), SingleActionGesture.Seek)
            setForTest(rightDoubleTapGesture(), SingleActionGesture.Seek)
            setForTest(playerSmoothSeek(), true)
        }

        sample {
            control(MR.strings.action_pause)
            expect("pause button to stop playback") { getPropertyBoolean("pause") == true }
            val pausedAt = position()
            control(AYMR.strings.action_play)
            expect("play button to resume the clock") {
                getPropertyBoolean("pause") == false && (getPropertyDouble("time-pos") ?: 0.0) > pausedAt + 0.1
            }
            control(MR.strings.action_pause)
            expect("pause before seeking") { getPropertyBoolean("pause") == true }
            // Keep the relative seek assertions independent of UI and decoder startup latency.
            mpv { command("seek", "1", "absolute+exact") }
            expect("seek baseline") {
                getPropertyBoolean("seeking") == false && (getPropertyDouble("time-pos") ?: 0.0) in 0.95..1.1
            }
            val start = position()
            press(KeyEvent.KEYCODE_DPAD_RIGHT)
            expect("forward seek from $start") {
                getPropertyBoolean("seeking") == false &&
                    getPropertyDouble("time-pos")?.let { abs(it - start - 3.0) < 0.2 } == true
            }
            press(KeyEvent.KEYCODE_DPAD_LEFT)
            expect("backward seek to $start") {
                getPropertyBoolean("seeking") == false &&
                    getPropertyDouble("time-pos")?.let { abs(it - start) < 0.2 } == true
            }

            assertEquals(1.0, mpv { getPropertyDouble("speed") })
            button(context.stringResource(AYMR.strings.player_speed, 1f))
            visibleText(label(AYMR.strings.player_sheets_speed_slider_label))
            // The trailing remove icon's touch target can overlap the center of a small chip.
            // Activate the chip itself and verify that the preset changes speed and remains available.
            val preset = context.stringResource(AYMR.strings.player_speed, 1.5f)
            val chip = node(hasText(preset) and hasClickAction()).assertIsDisplayed()
            chip.performSemanticsAction(SemanticsActions.OnClick)
            expect("1.5x preset") { getPropertyDouble("speed") == 1.5 }
            assertTrue("1.5" in prefs.speedPresets().get())
            dismissOverlay()

            assertEquals(0.0, mpv { getPropertyDouble("panscan") })
            control(AYMR.strings.action_screen_fit)
            expect("stretch to portrait display") {
                prefs.aspectState().get() == VideoAspect.Stretch &&
                    getPropertyDouble("video-aspect-override")?.let { it > 0.0 && it < 1.0 } == true
            }
            control(AYMR.strings.action_screen_fit)
            expect("crop to fill the surface") {
                prefs.aspectState().get() == VideoAspect.Crop && getPropertyDouble("panscan") == 1.0
            }
        }
    }

    @Test
    fun audioAndSubtitleTrackSwitchingAndExternalSubsWorkLive() {
        preparePlayer()
        setForTest(Injekt.get<AudioPreferences>().preferredAudioLanguages(), "en")
        val subs = Injekt.get<SubtitlePreferences>()
        with(subs) {
            setForTest(preferredSubLanguages(), "en")
            setForTest(subtitleWhitelist(), "")
            setForTest(subtitleBlacklist(), "")
            setForTest(subtitlesDelay(), 0)
            setForTest(subtitleFontSize(), 55)
            setForTest(subtitleSystemFonts, false)
        }
        val srt = asset("external_sub.srt")
        val ass = asset("external_sub.ass")
        sample {
            pause()
            expect("English audio and subtitles in a five-track file") {
                getPropertyInt("track-list/count") == 5 && getPropertyInt("aid") == 1 && getPropertyInt("sid") == 1
            }
            control(AYMR.strings.pref_player_audio)
            button("Japanese 660 Hz")
            expect("Japanese audio") { getPropertyInt("aid") == 2 }
            button("English 440 Hz")
            expect("English audio") { getPropertyInt("aid") == 1 }
            dismissOverlay()

            // Selecting another subtitle adds a secondary track. Removing the primary promotes it.
            control(AYMR.strings.pref_player_subtitle)
            button("Japanese captions")
            expect("dual subtitles") { getPropertyInt("sid") == 1 && getPropertyInt("secondary-sid") == 2 }
            button("English captions")
            expect("Japanese as primary") { getPropertyInt("sid") == 2 }
            button("English captions")
            expect("English as secondary") { getPropertyInt("secondary-sid") == 1 }
            button("Japanese captions")
            expect("English as primary") { getPropertyInt("sid") == 1 }

            text(AYMR.strings.player_sheets_track_delay).performClick()
            visibleText(label(AYMR.strings.player_sheets_sub_delay_title))
            node(hasSetTextAction() and hasText("0")).performTextReplacement("250")
            expect("quarter-second subtitle delay") { getPropertyDouble("sub-delay") == 0.25 }
            dismissOverlay()
            control(AYMR.strings.pref_player_subtitle)
            text(AYMR.strings.player_sheets_track_palette).performClick()
            visibleText(label(AYMR.strings.player_sheets_sub_typography_font_size))
            val fontSize = SemanticsMatcher("font size slider") {
                it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.range == 1f..100f
            }
            node(fontSize).performSemanticsAction(SemanticsActions.SetProgress) { it(62f) }
            expect("typography change in MPV and subtitle settings") {
                getPropertyInt("sub-font-size") == 62 && subs.subtitleFontSize().get() == 62
            }
            dismissOverlay()

            for ((index, file) in listOf(srt, ass).withIndex()) {
                val track = "track-list/${index + 5}"
                mpv { command("sub-add", file.absolutePath, "select", file.name) }
                expect("new selected external track ${file.name}") {
                    getPropertyInt("track-list/count") == index + 6 &&
                        getPropertyBoolean("$track/external") == true &&
                        getPropertyString("$track/title") == file.name &&
                        getPropertyInt("sid") == index + 3 && getPropertyInt("$track/id") == index + 3
                }
                // Move into a cue after the delay. An added but undecodable file cannot satisfy this.
                val (time, cue) = if (file == srt) "2" to "External SRT opening" else "6" to "External ASS main feature"
                mpv { command("seek", time, "absolute+exact") }
                expect("decoded caption from ${file.name}") {
                    getPropertyBoolean("seeking") == false && getPropertyString("sub-text")?.trim() == cue
                }
            }
        }
    }

    @Test
    fun customLuaButtonExecutesInsideLiveMpv() {
        preparePlayer()
        val name = "Lua $unique"
        val probe = "user-data/zoukan_lua_probe"
        runBlocking {
            val buttons = Injekt.get<CustomButtonRepository>()
            val favorites = buttons.getAll().filter { it.isFavorite }
            onCleanup {
                buttons.updatePartialCustomButtons(favorites.map { CustomButtonUpdate(it.id, isFavorite = true) })
            }
            val created = Injekt.get<CreateCustomButton>().await(
                name = name,
                onStartup = "local probe = '$probe'\nmp.set_property(probe, 'armed')",
                content = "mp.set_property_number('speed', 1.75)\nmp.set_property(probe, 'executed')",
                longPressContent = "",
            )
            assertEquals(CreateCustomButton.Result.Success, created)
            val button = buttons.getAll().single { it.name == name }
            onCleanup { buttons.deleteCustomButton(button.id) }
            val toggled = Injekt.get<ToggleFavoriteCustomButton>().await(button)
            assertEquals(ToggleFavoriteCustomButton.Result.Success, toggled)
        }

        sample {
            pause()
            // The dispatcher registers handlers asynchronously. Require the script's startup closure first.
            expect("Lua dispatcher to install $name") {
                getPropertyNode(probe)?.asString() == "armed" && getPropertyDouble("speed") == 1.0
            }
            button(name)
            expect("primary custom button to execute its Lua closure") {
                getPropertyNode(probe)?.asString() == "executed" && getPropertyDouble("speed") == 1.75
            }
        }
    }

    @Test
    fun pipTransitionAndAudioFocusLossRegainWorkCleanly() {
        preparePlayer()
        sample {
            val manager = context.getSystemService(AudioManager::class.java)
            // A second client requests transient focus. Android dispatches LOSS_TRANSIENT and then
            // GAIN to the activity's registered PlayerAudio listener when this client abandons it.
            val interruption = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setOnAudioFocusChangeListener { }
                .build()
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, manager.requestAudioFocus(interruption))
            val stoppedAt = try {
                expect("audio focus loss to pause PlayerAudio") { getPropertyBoolean("pause") == true }
                position()
            } finally {
                assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, manager.abandonAudioFocusRequest(interruption))
            }
            expect("audio focus gain to resume playback") {
                getPropertyBoolean("pause") == false && (getPropertyDouble("time-pos") ?: 0.0) > stoppedAt + 0.1
            }

            // enterPip builds the activity's real PictureInPictureParams and calls enterPictureInPictureMode.
            assertTrue("PiP request rejected", compose.runOnUiThread { activity.enterPip() })
            expect("active playback in picture-in-picture") {
                activity.isInPictureInPictureMode && getPropertyBoolean("pause") == false
            }
        }
    }

    @Test
    fun mpvUserFilesConfigLoadsCustomMpvConf() {
        // MPV options such as volume-max and sub-scale get overwritten by the live audio/subtitle preferences.
        val config = "osd-duration=2468\n"
        preparePlayer(userFiles = true, config = config)
        val scripts = checkNotNull(Injekt.get<AnimeStorageManager>().getScriptsDirectory())
        val script = checkNotNull(scripts.createFile("e2e_probe.lua"))
        script.openOutputStream().bufferedWriter().use {
            it.write("mp.set_property('user-data/zoukan_config_probe', 'mirrored')")
        }

        // The app writes the editor preference to mpv-user/mpv.conf while mirroring scripts from storage.
        val directory = runBlocking { MpvConfig.prepare(context, Injekt.get()) }
        assertEquals(context.filesDir.resolve("mpv-user"), directory)
        assertEquals(config, directory.resolve("mpv.conf").readText())
        sample {
            expect("custom mpv.conf and script loaded by the same native player") {
                getPropertyInt("osd-duration") == 2468 &&
                    getPropertyNode("user-data/zoukan_config_probe")?.asString() == "mirrored"
            }
        }
    }

    @Test
    fun spoofedAniSkipIntervalSkipsIntro() {
        preparePlayer()
        with(Injekt.get<PlayerPreferences>()) {
            setForTest(enableSkipIntro(), true)
            setForTest(autoSkipIntro(), false)
            setForTest(enableNetflixStyleIntroSkip(), false)
        }
        val http = loopback()
        http.respond = { call ->
            check(call.route == "GET /v2/skip-times/42/1")
            check(call.parameters["episodeLength"] == listOf("8"))
            http.json(
                """
                {"found":true,"results":[{"interval":{"startTime":0.0,"endTime":4.0},
                  "skipType":"op","skipId":"test-op","episodeLength":8.0}]}
                """.trimIndent(),
            )
        }
        val api = AniSkipApi(http.trackerNetwork(context).client)
        val timestamps = runBlocking { checkNotNull(api.getResult(42L, 1, 8L)) }
        assertEquals(listOf(TimeStamp(0.0, 4.0, "Opening", ChapterType.Opening)), timestamps)
        assertEquals(1, http.calls.size)

        // The serialized hoster goes through PlayerActivity.setupChapters and PlayerViewModel.addTimestamps.
        val video = Video(uri(asset(SAMPLE)).toString(), SAMPLE, timestamps = timestamps, initialized = true)
        withPlayback(libraryIntent(video), 320, 180) {
            pause()
            assertTrue(position() < 4.0)
            expect("opening and its end chapter") {
                getPropertyInt("chapter-list/count") == 2 && getPropertyInt("chapter") == 0 &&
                    getPropertyDouble("chapter-list/1/time") == 4.0
            }
            val skip = context.stringResource(
                AYMR.strings.player_skip_action,
                label(AYMR.strings.player_chapter_type_opening),
            )
            button(skip)
            expect("skip action to seek to the next chapter while still paused") {
                getPropertyInt("chapter") == 1 && getPropertyBoolean("pause") == true &&
                    getPropertyBoolean("seeking") == false &&
                    (getPropertyDouble("time-pos") ?: 0.0) in 4.0..4.15
            }
            control(AYMR.strings.action_play)
            expect("playback past the opening") { (getPropertyDouble("time-pos") ?: 0.0) > 4.0 }
        }
    }

    @Test
    fun corruptAndHttp404VideosRecoverWithoutCrash() {
        preparePlayer()
        val corrupt = clips.resolve("corrupt.mp4").apply { writeBytes(ByteArray(64) { 0x7f }) }
        val opened = AtomicBoolean()

        @Suppress("DEPRECATION")
        val observer = object : FileObserver(corrupt.absolutePath, FileObserver.OPEN) {
            override fun onEvent(event: Int, path: String?) {
                opened.set(true)
            }
        }
        observer.startWatching()
        try {
            expectLoadFailure(PlayerActivity.newFileIntent(context, uri(corrupt), corrupt.name))
            await("corrupt file to reach the player") { opened.get() }
        } finally {
            observer.stopWatching()
        }

        val http = loopback()
        http.respond = { call ->
            check(call.route == "GET /missing.mp4")
            NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.NOT_FOUND, "text/plain", "Missing video")
        }
        // ACTION_VIEW rejects HTTP before MPV starts. A library hoster exercises the native HTTP error path.
        expectLoadFailure(libraryIntent(Video("${http.url}/missing.mp4", "Missing", initialized = true)))
        assertTrue(http.calls.any { it.route == "GET /missing.mp4" })

        // Prove a fresh native engine and the main thread both work after the two failed loads.
        sample { pause() }
        tag("nav_library")
    }

    private fun expectLoadFailure(intent: Intent) {
        withMediaActivity<PlayerActivity>(intent) { activity ->
            // Wait for the app's error handler to finish the activity before the fixture's finally runs.
            await("automatic finish for failed video", 30_000) {
                compose.runOnUiThread {
                    activity.isFinishing && activity.lifecycle.currentState == Lifecycle.State.DESTROYED
                }
            }
        }
    }

    private companion object {
        const val SAMPLE = "sample_multitrack.mkv"
    }
}
