/*
 * Copyright 2024 Abdallah Mehiz
 * https://github.com/abdallahmehiz/mpvKt
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

/*
 * Code is a mix between PlayerActivity from mpvKt and the former
 * PlayerActivity from Aniyomi.
 */

package eu.kanade.tachiyomi.ui.player

import android.app.PictureInPictureParams
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import eu.kanade.tachiyomi.animesource.model.ChapterType
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.player.utils.ChapterUtils.Companion.getStringRes
import eu.kanade.tachiyomi.util.system.toShareIntent
import eu.kanade.tachiyomi.util.system.toast
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.MPVNode
import `is`.xyz.mpv.prepareMemoryForPlayback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.math.ceil
import kotlin.math.floor

internal fun shouldAvoidPlayerCutout(orientation: Int, fullscreen: Boolean, inPip: Boolean): Boolean =
    !inPip && (!fullscreen || orientation == Configuration.ORIENTATION_PORTRAIT)

class PlayerActivity : BaseActivity() {
    // The view owns the native handle. Its flows must never survive into a recreated Activity.
    private val playbackStore = ViewModelStore()
    private lateinit var viewModel: PlayerViewModel
    private lateinit var player: AniyomiMPVView
    private var playerContent: ComposeView? = null
    private val playerObserver = PlayerObserver(this)
    private val mpv get() = viewModel.mpv
    private val playerPreferences: PlayerPreferences = Injekt.get()
    private val windowInsetsController by lazy { WindowCompat.getInsetsController(window, window.decorView) }
    private var audio: PlayerAudio? = null
    private var fileJob: Job? = null
    private var videoBounds: Rect? = null
    private var avoidDisplayCutout by mutableStateOf(false)
    private var pipReceiver: BroadcastReceiver? = null
    private var resumed = false
    private var closing = false
    private var launchingIntent: Intent? = null
    private var pausedBeforeLeaving = false

    internal val active: Boolean
        get() = ::viewModel.isInitialized && !closing && !player.isExiting && !isFinishing

    val isPipSupportedAndEnabled by lazy {
        playerPreferences.enablePip().get() &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }

    companion object {
        private const val STATE_EPISODE = "player_episode"
        private const val STATE_POSITION = "player_position"
        private const val STATE_PAUSED = "player_paused"

        fun newIntent(context: Context, animeId: Long, episodeId: Long): Intent =
            newIntent(context, animeId, episodeId, null)

        fun newIntent(
            context: Context,
            animeId: Long,
            episodeId: Long,
            hostList: List<Hoster>?,
            hostIndex: Int = -1,
            vidIndex: Int = -1,
        ): Intent = PlayerRequest.Library(animeId, episodeId, hostList, hostIndex, vidIndex)
            .writeTo(Intent(context, PlayerActivity::class.java))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)

        /** Play a local clip with no library, history or tracker side effects. */
        fun newFileIntent(context: Context, uri: Uri, title: String? = null): Intent =
            Intent(context, PlayerActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                setDataAndType(uri, "video/*")
                putExtra(Intent.EXTRA_TITLE, title)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        registerSecureActivity(this)
        super.onCreate(savedInstanceState)
        prepareMemoryForPlayback(applicationContext)
        player = AniyomiMPVView(this)
        setupPlayerOrientation()
        onBackPressedDispatcher.addCallback(this) { backPressed() }

        lifecycleScope.launch {
            try {
                player.initialize(playerObserver, memoryPrepared = true)
                if (closing || isFinishing) return@launch
                val engine = checkNotNull(player.mpv)
                val factory = viewModelFactory {
                    initializer { PlayerViewModel(application, engine) }
                }
                viewModel = ViewModelProvider.create(playbackStore, factory)[PlayerViewModel::class]
                audio = PlayerAudio(this@PlayerActivity, viewModel, ::finish)
                audio?.start()
                if (resumed || isInPictureInPictureMode) audio?.enter()
                lifecycleScope.launch { viewModel.eventFlow.collect(::onPlayerEvent) }
                installPlayerContent()
                if (resumed) restoreVolume()
                viewModel.setVisible(resumed || isInPictureInPictureMode)
                val pending = launchingIntent
                launchingIntent = null
                open(pending ?: intent, if (pending == null) savedInstanceState else null)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                setInitialEpisodeError(error)
            } catch (error: LinkageError) {
                setInitialEpisodeError(error)
            }
        }
    }

    private fun installPlayerContent() {
        val content = ComposeView(this)
        playerContent = content
        setContentView(content)
        content.setContent {
            PlayerHost(
                player = player,
                viewModel = viewModel,
                avoidDisplayCutout = avoidDisplayCutout,
                onBoundsChanged = ::onVideoBoundsChanged,
                onBackPress = ::backPressed,
            )
        }
    }

    private fun onVideoBoundsChanged(bounds: Rect) {
        if (bounds.isEmpty || bounds == videoBounds || isInPictureInPictureMode || !active) return
        videoBounds = bounds
        if (playerPreferences.aspectState().get() == VideoAspect.Stretch) {
            changeVideoAspect(VideoAspect.Stretch)
        }
        updatePip()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (active) open(intent) else launchingIntent = intent
    }

    private fun open(intent: Intent, state: Bundle? = null) {
        val request = PlayerRequest.parse(intent)
        if (request == null) {
            toast(AYMR.strings.no_episode_loaded)
            finish()
            return
        }
        fileJob?.cancel()
        val restored = state?.getLong(STATE_EPISODE, -1) ?: -1
        val selected = if (request is PlayerRequest.Library && restored > 0 && restored != request.episodeId) {
            PlayerRequest.Library(request.animeId, restored)
        } else {
            request
        }
        viewModel.open(
            selected,
            state?.getLong(STATE_POSITION, -1)?.takeIf { it >= 0 },
            state?.getBoolean(STATE_PAUSED) == true,
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (active) {
            viewModel.saveCurrentEpisodeWatchingProgress()
            viewModel.currentEpisode.value?.let { outState.putLong(STATE_EPISODE, it.id) }
            if (!viewModel.isLoadingEpisode.value) {
                outState.putLong(STATE_POSITION, viewModel.positionMs())
                outState.putBoolean(STATE_PAUSED, if (resumed) viewModel.paused == true else pausedBeforeLeaving)
            }
        }
        super.onSaveInstanceState(outState)
    }

    private fun onPlayerEvent(event: PlayerViewModel.Event) {
        if (!active) return
        when (event) {
            is PlayerViewModel.Event.SavedImage -> onSaveImageResult(event.result)
            is PlayerViewModel.Event.ShareImage -> onShareImageResult(event.uri, event.seconds)
            is PlayerViewModel.Event.SetCoverResult -> onSetAsArtResult(event.result, event.artType)
            is PlayerViewModel.Event.ShowToast -> toast(event.stringResource)
            is PlayerViewModel.Event.ShowToastString -> toast(event.string)
            is PlayerViewModel.Event.ChangeEpisode -> changeEpisode(event.episodeId)
            is PlayerViewModel.Event.SetVideo -> {
                if (viewModel.currentVideo.value === event.video) setVideo(event.video, event.positionMs)
            }
            is PlayerViewModel.Event.SetStatusBar -> {
                if (event.show) {
                    windowInsetsController.show(WindowInsetsCompat.Type.statusBars())
                } else {
                    windowInsetsController.hide(WindowInsetsCompat.Type.statusBars())
                }
            }
            is PlayerViewModel.Event.SetBrightness -> {
                window.attributes = window.attributes.apply { screenBrightness = event.brightness }
            }
            is PlayerViewModel.Event.ChangeVideoAspect -> changeVideoAspect(event.aspect, userInitiated = true)
            PlayerViewModel.Event.CycleRotations -> cycleRotations()
            is PlayerViewModel.Event.SetKeyboard -> setKeyboard(event.show)
            PlayerViewModel.Event.ToggleKeyboard -> {
                val insets = androidx.core.view.ViewCompat.getRootWindowInsets(window.decorView)
                setKeyboard(insets?.isVisible(WindowInsetsCompat.Type.ime()) != true)
            }
            is PlayerViewModel.Event.SetVideoLoadError -> setInitialEpisodeError(event.error)
        }
    }

    private fun setKeyboard(visible: Boolean) {
        if (visible) {
            windowInsetsController.show(WindowInsetsCompat.Type.ime())
        } else {
            windowInsetsController.hide(WindowInsetsCompat.Type.ime())
        }
    }

    override fun onStart() {
        super.onStart()
        windowInsetsController.hide(WindowInsetsCompat.Type.systemBars())
        windowInsetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        updatePlayerCutout(resources.configuration, isInPictureInPictureMode)
    }

    private fun updatePlayerCutout(config: Configuration, inPip: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        avoidDisplayCutout = shouldAvoidPlayerCutout(config.orientation, playerPreferences.playerFullscreen().get(), inPip)
        val mode = if (avoidDisplayCutout) {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
        } else {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (window.attributes.layoutInDisplayCutoutMode != mode) {
            window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = mode }
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (active) {
            audio?.enter()
            viewModel.setVisible(true)
            restoreVolume()
        }
    }

    private fun AudioManager.musicVolumeBounds(): IntRange {
        val min = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) getStreamMinVolume(AudioManager.STREAM_MUSIC) else 0
        return min..getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    }

    private fun restoreVolume() {
        val manager = getSystemService(AudioManager::class.java)
        val stream = AudioManager.STREAM_MUSIC
        var volume = manager.getStreamVolume(stream)
        if (!manager.isVolumeFixed) {
            val saved = playerPreferences.volumeToRestore(manager.musicVolumeBounds())
            if (saved != null && saved != volume) {
                try {
                    manager.setStreamVolume(stream, saved, 0)
                } catch (error: SecurityException) {
                    logcat(LogPriority.WARN, error) { "Unable to restore music volume" }
                }
                volume = manager.getStreamVolume(stream)
            }
        }
        viewModel.currentVolume.value = volume
        if (volume < viewModel.maxVolume) viewModel.changeMPVVolumeTo(100)
        if (playerPreferences.rememberPlayerBrightness().get()) {
            val value = playerPreferences.playerBrightnessValue().get()
            if (value >= 0f) viewModel.changeBrightnessTo(value)
        }
    }

    override fun onPause() {
        resumed = false
        // Finishing activities are already inactive when Back triggers onPause.
        if (::viewModel.isInitialized) {
            val manager = getSystemService(AudioManager::class.java)
            if (!manager.isVolumeFixed) {
                playerPreferences.savePlayerVolume(
                    manager.getStreamVolume(AudioManager.STREAM_MUSIC),
                    manager.musicVolumeBounds(),
                )
            }
        }
        if (active) {
            pausedBeforeLeaving = mpv.getPropertyBoolean("pause") == true && !viewModel.isLoadingEpisode.value
            if (isInPictureInPictureMode) {
                viewModel.saveCurrentEpisodeWatchingProgress()
            } else {
                viewModel.setVisible(false)
            }
        }
        super.onPause()
    }

    override fun onStop() {
        if (active) {
            viewModel.setVisible(false)
            audio?.leave()
            val brightness = window.attributes.screenBrightness
            if (playerPreferences.rememberPlayerBrightness().get() && brightness >= 0) {
                playerPreferences.playerBrightnessValue().set(brightness)
            }
        }
        super.onStop()
    }

    override fun onDestroy() {
        closing = true
        fileJob?.cancel()
        try {
            try {
                releaseMediaControls()
            } finally {
                releasePlayback()
            }
        } finally {
            try {
                playerContent?.disposeComposition()
            } finally {
                playerContent = null
                super.onDestroy()
            }
        }
    }

    private fun releaseMediaControls() {
        try {
            pipReceiver?.let(::unregisterReceiver)
            pipReceiver = null
        } finally {
            audio?.close()
            audio = null
        }
    }

    private fun releasePlayback() {
        try {
            // Cancel property collectors before closing the native player that supplies them.
            playbackStore.clear()
        } finally {
            if (::player.isInitialized) player.destroy()
        }
    }

    private fun backPressed() {
        if (active) {
            when {
                viewModel.dialogShown.value != Dialogs.None -> return viewModel.showDialog(Dialogs.None)
                viewModel.panelShown.value != Panels.None -> return viewModel.showPanel(Panels.None)
                viewModel.sheetShown.value == Sheets.Screenshot -> return viewModel.closeScreenshot()
                viewModel.sheetShown.value != Sheets.None -> return viewModel.showSheet(Sheets.None)
                autoPip() && enterPip() -> return
            }
        }
        finish()
    }

    private fun autoPip() = active && isPipSupportedAndEnabled && playerPreferences.pipOnExit().get() &&
        mpv.getPropertyBoolean("pause") == false && !viewModel.isLoadingEpisode.value

    override fun onUserLeaveHint() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && autoPip()) enterPip()
        super.onUserLeaveHint()
    }

    fun enterPip(): Boolean {
        if (!active || !isPipSupportedAndEnabled || viewModel.isLoadingEpisode.value) return false
        return runCatching { enterPictureInPictureMode(createPipParams()) }.getOrDefault(false)
    }

    private fun updatePip() {
        if (!active || !isPipSupportedAndEnabled) return
        runCatching { setPictureInPictureParams(createPipParams()) }
            .onFailure { logcat(LogPriority.WARN, it) { "Unable to update picture-in-picture" } }
    }

    private fun createPipParams(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            builder.setTitle(viewModel.animeTitle.value).setSubtitle(viewModel.mediaTitle.value)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoPip())
            builder.setSeamlessResizeEnabled(true)
        }
        builder.setActions(
            createPipActions(
                context = this,
                isPaused = mpv.getPropertyBoolean("pause") != false,
                replaceWithPrevious = playerPreferences.pipReplaceWithPrevious().get(),
                playlistCount = viewModel.currentPlaylist.value.size,
                playlistPosition = viewModel.currentEpisodeIndex.value,
            ),
        )
        videoBounds?.let { builder.setSourceRectHint(it) }
        player.getVideoOutAspect()?.takeIf { it in 0.42..2.38 }?.let {
            builder.setAspectRatio(Rational((it * 1000).toInt(), 1000))
        }
        return builder.build()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        updatePlayerCutout(newConfig, isInPictureInPictureMode)
        if (!isInPictureInPictureMode) {
            pipReceiver?.let(::unregisterReceiver)
            pipReceiver = null
        } else if (active && pipReceiver == null) {
            // Android can deliver onPause before the automatic PiP transition.
            val resumePlayback = !resumed && !pausedBeforeLeaving && !viewModel.isLoadingEpisode.value
            audio?.enter()
            viewModel.setVisible(true)
            if (resumePlayback) viewModel.unpause()
            viewModel.hideControls()
            viewModel.hideSeekBar()
            viewModel.isBrightnessSliderShown.value = false
            viewModel.isVolumeSliderShown.value = false
            viewModel.sheetShown.value = Sheets.None
            viewModel.panelShown.value = Panels.None
            viewModel.dialogShown.value = Dialogs.None
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (!active || intent?.action != PIP_INTENTS_FILTER) return
                    when (intent.getIntExtra(PIP_INTENT_ACTION, 0)) {
                        PIP_PAUSE -> viewModel.pause()
                        PIP_PLAY -> viewModel.unpause()
                        PIP_NEXT -> viewModel.changeEpisode(false)
                        PIP_PREVIOUS -> viewModel.changeEpisode(true)
                        PIP_SKIP -> viewModel.seekBy(10)
                    }
                }
            }
            ContextCompat.registerReceiver(
                this,
                receiver,
                IntentFilter(PIP_INTENTS_FILTER),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            pipReceiver = receiver
            updatePip()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updatePlayerCutout(newConfig, isInPictureInPictureMode)
    }

    private fun setupPlayerOrientation() {
        if (player.isExiting || isInPictureInPictureMode) return
        requestedOrientation = when (playerPreferences.defaultPlayerOrientationType().get()) {
            PlayerOrientation.Free -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
            PlayerOrientation.Video -> if ((player.getVideoOutAspect() ?: return) > 1.0) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }

            PlayerOrientation.Portrait -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            PlayerOrientation.ReversePortrait -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            PlayerOrientation.SensorPortrait -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            PlayerOrientation.Landscape -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            PlayerOrientation.ReverseLandscape -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            PlayerOrientation.SensorLandscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (!active) return super.onKeyDown(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                viewModel.changeVolumeBy(1)
                viewModel.displayVolumeSlider()
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                viewModel.changeVolumeBy(-1)
                viewModel.displayVolumeSlider()
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> viewModel.handleLeftDoubleTap()
            KeyEvent.KEYCODE_DPAD_RIGHT -> viewModel.handleRightDoubleTap()
            KeyEvent.KEYCODE_SPACE -> viewModel.pauseUnpause()
            KeyEvent.KEYCODE_MEDIA_STOP -> finish()

            KeyEvent.KEYCODE_MEDIA_REWIND -> viewModel.handleLeftDoubleTap()
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> viewModel.handleRightDoubleTap()

            // Forward other keys to bindings defined in input.conf.
            else -> {
                return (event != null && player.onKey(event)) || super.onKeyDown(keyCode, event)
            }
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (active && event != null && player.onKey(event)) return true
        return super.onKeyUp(keyCode, event)
    }

    internal fun onPlaybackChanged(paused: Boolean) {
        if (!active) return
        if (paused) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        audio?.updatePlayback(paused)
        updatePip()
    }

    internal fun onLuaInvocation(property: String, value: String) = viewModel.handleLuaInvocation(property, value)

    internal fun onAspectChanged() {
        updatePip()
        if (playerPreferences.defaultPlayerOrientationType().get() == PlayerOrientation.Video) setupPlayerOrientation()
    }

    internal fun onTrackLoadedFailure(url: String) = viewModel.onTrackLoadedFailure(url)

    internal fun endFile() = viewModel.onEndOfFile()

    internal fun event(eventId: Int, node: MPVNode) {
        when (eventId) {
            MPV.mpvEvent.MPV_EVENT_FILE_LOADED -> fileLoaded()
            MPV.mpvEvent.MPV_EVENT_PLAYBACK_RESTART -> audio?.updatePlayback(mpv.getPropertyBoolean("pause") == true)
            MPV.mpvEvent.MPV_EVENT_END_FILE -> {
                val fileError = node.asMap()?.get("file_error") ?: return
                val message = playerObserver.httpError ?: fileError.asString()
                    ?: stringResource(AYMR.strings.no_available_videos)
                playerObserver.httpError = null
                toast(message)
                viewModel.onPlaybackError(IllegalStateException(message))
            }
        }
    }

    internal fun changeEpisode(episodeId: Long?) {
        if (!active || episodeId == null || episodeId == viewModel.currentEpisode.value?.id) return
        fileJob?.cancel()
        viewModel.switchTo(episodeId)
        if (isInPictureInPictureMode && playerPreferences.pipEpisodeToasts().get()) {
            toast(viewModel.mediaTitle.value)
        }
    }

    private fun setVideo(video: Video, positionMs: Long) {
        fileJob?.cancel()
        fileJob = lifecycleScope.launch {
            try {
                val url = video.playbackUrl(applicationContext)
                val configured = player.mpvOptionNames
                val owner = lifecycleScope.coroutineContext.job
                val proxy = withIOContext {
                    mpvHttpProxyOption(configured, url) { Injekt.get<NetworkHelper>().proxyUrlFor(it, owner) }
                }
                // MPV needs the attached Android surface before initializing the video output.
                player.awaitSurface()
                if (!active || viewModel.currentVideo.value !== video) return@launch
                val source = viewModel.currentSource.value as? AnimeHttpSource
                val headers = if (viewModel.isEpisodeOnline.value) video.headers ?: source?.headers else null
                // Replace all previous headers so credentials aren't reused by a later file.
                val httpFields = headers?.joinToString(",") { (key, value) ->
                    key + ": " + value.replace(",", "\\,")
                }.orEmpty()
                mpv.setPropertyString("http-header-fields", httpFields)
                proxy?.let { (key, value) -> mpv.setPropertyString(key, value) }
                playerObserver.httpError = null
                val options = video.mpvArgs.filterNot { it.first == "http-proxy" } + listOf(
                    "start" to (positionMs.coerceAtLeast(0) / 1000.0).toString(),
                    "sid" to "no",
                    "aid" to "no",
                )
                mpv.command("loadfile", url.resolveForMpv(this@PlayerActivity), "replace", "0", formatMpvOptions(options))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (active && viewModel.currentVideo.value === video) viewModel.onPlaybackError(error)
            }
        }
    }

    private fun fileLoaded() {
        if (viewModel.currentVideo.value == null) return
        setMpvMediaTitle()
        setupPlayerOrientation()
        setupChapters()
        changeVideoAspect(playerPreferences.aspectState().get())
        viewModel.onFileLoaded()
        audio?.updateMetadata()
        updatePip()
    }

    private fun onShareImageResult(uri: Uri, seconds: String) {
        val message = stringResource(
            AYMR.strings.share_screenshot_info,
            viewModel.animeTitle.value,
            viewModel.mediaTitle.value,
            seconds,
        )
        startActivity(uri.toShareIntent(applicationContext, message = message))
    }

    private fun setInitialEpisodeError(error: Throwable) {
        if (error is PlayerViewModel.ExceptionWithStringResource) {
            toast(error.stringResource)
        } else {
            toast(error.message)
        }
        logcat(LogPriority.ERROR, error)
        finish()
    }

    /**
     * Called from the presenter when a screenshot is saved or fails. It shows a message
     * or logs the event depending on the [result].
     */
    private fun onSaveImageResult(result: PlayerViewModel.SaveImageResult) {
        when (result) {
            is PlayerViewModel.SaveImageResult.Success -> {
                toast(MR.strings.picture_saved)
            }
            is PlayerViewModel.SaveImageResult.Error -> {
                toast(MR.strings.error_saving_picture)
                logcat(LogPriority.ERROR, result.error)
            }
        }
    }

    /**
     * Called from the presenter when a screenshot is set as art or fails.
     * It shows a different message depending on the [result].
     */
    private fun onSetAsArtResult(result: SetAsCover, artType: ArtType) {
        toast(
            when (result) {
                SetAsCover.Success ->
                    when (artType) {
                        ArtType.Cover -> MR.strings.cover_updated
                        ArtType.Background -> AYMR.strings.background_updated
                        ArtType.Thumbnail -> AYMR.strings.thumbnail_updated
                    }
                SetAsCover.AddToLibraryFirst -> MR.strings.notification_first_add_to_library
                SetAsCover.Error -> MR.strings.notification_cover_update_failed
            },
        )
    }

    private fun changeVideoAspect(aspect: VideoAspect, userInitiated: Boolean = false) {
        var ratio = -1.0
        val pan: Double
        when (aspect) {
            VideoAspect.Crop -> {
                pan = 1.0
            }

            VideoAspect.Fit -> {
                pan = 0.0
            }

            VideoAspect.Stretch -> {
                videoBounds?.let { ratio = it.width() / it.height().toDouble() }
                pan = 0.0
            }
        }
        viewModel.setAspect(aspect, pan, ratio, userInitiated)
    }

    private fun cycleRotations() {
        // The requested mode can be free or video-based. Toggle the actual display orientation.
        val orientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            PlayerOrientation.SensorPortrait
        } else {
            PlayerOrientation.SensorLandscape
        }
        playerPreferences.defaultPlayerOrientationType().set(orientation)
        setupPlayerOrientation()
    }

    private fun setupChapters() {
        if (player.isExiting) return

        val timestamps = viewModel.currentVideo.value?.timestamps?.takeIf { it.isNotEmpty() }
            ?.map { timestamp ->
                if (timestamp.name.isEmpty() && timestamp.type != ChapterType.Other) {
                    timestamp.copy(
                        name = timestamp.type.getStringRes()?.let(::stringResource) ?: "",
                    )
                } else {
                    timestamp
                }
            }
            ?: return

        viewModel.addTimestamps(timestamps)
    }

    private fun setMpvMediaTitle() {
        if (player.isExiting) return
        val anime = viewModel.currentAnime.value ?: run {
            mpv.setPropertyString("force-media-title", viewModel.mediaTitle.value)
            return
        }
        val episode = viewModel.currentEpisode.value ?: return

        // Write to mpv table
        mpv.setPropertyString("user-data/current-anime/episode-title", episode.name)

        val epNumber = episode.episodeNumber.let { number ->
            if (ceil(number) == floor(number)) number.toInt() else number
        }.toString().padStart(2, '0')

        val title = stringResource(
            AYMR.strings.mpv_media_title,
            anime.title,
            epNumber,
            episode.name,
        )

        mpv.setPropertyString("force-media-title", title)
    }
}
