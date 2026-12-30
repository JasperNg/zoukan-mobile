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

package eu.kanade.tachiyomi.ui.player

import android.content.Context
import android.os.Environment
import android.util.AttributeSet
import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.annotation.MainThread
import animiru.feature.mpvfiles.MpvConfig
import eu.kanade.tachiyomi.ui.player.controls.components.panels.toColorHexString
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.AudioPreferences
import eu.kanade.tachiyomi.ui.player.settings.DecoderPreferences
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.SubtitleAssOverride
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import `is`.xyz.mpv.KeyMapping
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.MPVView
import `is`.xyz.mpv.configureDemuxer
import `is`.xyz.mpv.prepareMemoryForPlayback
import logcat.LogPriority
import logcat.logcat
import uy.kohesive.injekt.injectLazy
import java.io.File

class AniyomiMPVView(context: Context, attributes: AttributeSet? = null) : MPVView(context, attributes) {

    private val playerPreferences: PlayerPreferences by injectLazy()
    private val decoderPreferences: DecoderPreferences by injectLazy()
    private val subtitlePreferences: SubtitlePreferences by injectLazy()
    private val audioPreferences: AudioPreferences by injectLazy()
    private val advancedPreferences: AdvancedPlayerPreferences by injectLazy()
    internal var mpvOptionNames = emptySet<String>()
        private set
    private var configDirectory: File? = null
    private var preparing = false

    // Set mpv option unless it's present in mpv.conf
    private fun setSafeOptionString(name: String, value: String) {
        if (name in mpvOptionNames) return
        mpv?.setOptionString(name, value)
    }

    /**
     * Returns the video aspect ratio. Rotation is taken into account.
     */
    fun getVideoOutAspect(): Double? {
        return mpv?.getPropertyDouble("video-params/aspect")?.let {
            if (it < 0.001) return 0.0
            if ((mpv?.getPropertyInt("video-params/rotate") ?: 0) % 180 == 90) 1.0 / it else it
        }
    }

    /** Create a view-owned player after preparing local files off the main thread. */
    @MainThread
    suspend fun initialize(
        observer: MPV.EventObserver? = null,
        logObserver: MPV.LogObserver? = observer as? MPV.LogObserver,
        memoryPrepared: Boolean = false,
    ) {
        check(mpv == null && !preparing) { "A player is already attached or being prepared" }
        isExiting = false
        preparing = true
        val app = context.applicationContext
        val directory = try {
            MpvConfig.prepare(app, advancedPreferences).also { installButtonDispatcher(it) }
        } finally {
            preparing = false
        }
        if (isExiting) return
        configDirectory = directory
        if (!memoryPrepared) prepareMemoryForPlayback(app)
        val cachePath = app.cacheDir.path
        val player = MPV(app) {
            it.setOptionString("config", "yes")
            it.setOptionString("config-dir", directory.path)
            it.setOptionString("gpu-shader-cache-dir", cachePath)
            it.setOptionString("icc-cache-dir", cachePath)
            it.setOptionString("keep-open", "yes")
        }
        attachPlayer(player, observer, logObserver, owned = true)
    }

    /** Attach a retained player. Its owner closes it in onCleared() after the last view detaches. */
    @MainThread
    fun init(
        mpvInst: MPV,
        observer: MPV.EventObserver? = null,
        logObserver: MPV.LogObserver? = observer as? MPV.LogObserver,
    ) {
        check(!preparing) { "A player is being prepared" }
        prepareMemoryForPlayback(context)
        attachPlayer(mpvInst, observer, logObserver, owned = false)
    }

    override fun configurePlayer() {
        mpvOptionNames = configuredOptionNames(advancedPreferences.mpvConf().get())
        setVo(if (decoderPreferences.gpuNext().get()) "gpu-next" else "gpu")
        mpv?.setPropertyBoolean("pause", true)
        setSafeOptionString("profile", "fast")
        mpv?.setOptionString("hwdec", if (decoderPreferences.tryHWDecoding().get()) "auto" else "no")

        if (decoderPreferences.useYUV420P().get()) {
            mpv?.setOptionString("vf", "format=yuv420p")
        }
        setSafeOptionString("msg-level", "all=warn")

        mpv?.setPropertyBoolean("input-default-bindings", true)

        mpv?.setOptionString("idle", "yes")
        mpv?.setOptionString("ytdl", "no")
        setSafeOptionString("tls-verify", "yes")
        val directory = configDirectory ?: MpvConfig.directory(context.filesDir, advancedPreferences.mpvUserFiles().get())
        setSafeOptionString("tls-ca-file", directory.resolve("cacert.pem").path)

        configureDemuxer(context, ::setSafeOptionString)

        context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)?.let {
            setSafeOptionString("screenshot-directory", it.path)
        }

        VideoFilters.entries.forEach {
            mpv?.setOptionString(it.mpvProperty, it.preference(decoderPreferences).get().toString())
        }

        mpv?.setOptionString("speed", playerPreferences.playerSpeed().get().toString())
        // workaround for <https://github.com/mpv-player/mpv/issues/14651>
        setSafeOptionString("vd-lavc-film-grain", "cpu")

        postInitOptions()
        setupSubtitlesOptions()
        setupAudioOptions()
        observeProperties()
    }

    fun observeProperties() {
        for ((name, format) in observedProps) mpv?.observeProperty(name, format)
    }

    fun postInitOptions() {
        when (decoderPreferences.debanding().get()) {
            Debanding.None -> {}
            Debanding.CPU -> mpv?.setOptionString("vf", "gradfun=radius=12")
            Debanding.GPU -> mpv?.setOptionString("deband", "yes")
        }

        advancedPreferences.playerStatisticsPage().get().let {
            if (it != 0) {
                mpv?.command("script-binding", "stats/display-stats-toggle")
                mpv?.command("script-binding", "stats/display-page-$it")
            }
        }
    }

    fun onKey(event: KeyEvent): Boolean {
        val action = when (event.action) {
            KeyEvent.ACTION_DOWN -> "keydown"
            KeyEvent.ACTION_UP -> "keyup"
            else -> return false
        }
        if (KeyEvent.isModifierKey(event.keyCode)) return false

        var mapped = KeyMapping[event.keyCode]
        if (mapped == null) {
            // Fallback to produced glyph
            if (!event.isPrintingKey) {
                if (event.repeatCount == 0) {
                    logcat(LogPriority.DEBUG) { "Unmapped non-printable key ${event.keyCode}" }
                }
                return false
            }

            val ch = event.unicodeChar
            if (ch.and(KeyCharacterMap.COMBINING_ACCENT) != 0) {
                return false // dead key
            }
            mapped = ch.toChar().toString()
        }

        if (event.repeatCount > 0) {
            return true // eat event but ignore it, mpv has its own key repeat
        }

        val mod: MutableList<String> = mutableListOf()
        event.isShiftPressed && mod.add("shift")
        event.isCtrlPressed && mod.add("ctrl")
        event.isAltPressed && mod.add("alt")
        event.isMetaPressed && mod.add("meta")

        mod.add(mapped)
        mpv?.command(action, mod.joinToString("+"))

        return true
    }

    private val observedProps = mapOf(
        "pause" to MPV.mpvFormat.MPV_FORMAT_FLAG,
        "video-params/aspect" to MPV.mpvFormat.MPV_FORMAT_DOUBLE,
        "eof-reached" to MPV.mpvFormat.MPV_FORMAT_FLAG,

        "user-data/aniyomi/show_text" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/toggle_ui" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/show_panel" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/software_keyboard" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/set_button_title" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/reset_button_title" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/toggle_button" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/switch_episode" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/pause" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/seek_by" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/seek_to" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/seek_by_with_text" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/seek_to_with_text" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/launch_int_picker" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/show_seek_text" to MPV.mpvFormat.MPV_FORMAT_STRING,
    )

    private fun setupAudioOptions() {
        audioPreferences.audioChannels().get().let { mpv?.setOptionString(it.property, it.value) }
        mpv?.setOptionString("alang", audioPreferences.preferredAudioLanguages().get())
        mpv?.setOptionString("audio-delay", (audioPreferences.audioDelay().get() / 1000.0).toString())
        mpv?.setOptionString("audio-pitch-correction", if (audioPreferences.enablePitchCorrection().get()) "yes" else "no")
        mpv?.setOptionString("volume-max", (audioPreferences.volumeBoostCap().get() + 100).toString())
    }

    private fun setupSubtitlesOptions() {
        val useMargins = if (subtitlePreferences.subtitleBlackBars().get()) "yes" else "no"
        mpv?.setOptionString("sub-ass-force-margins", useMargins)
        mpv?.setOptionString("sub-use-margins", useMargins)
        mpv?.setOptionString("slang", subtitlePreferences.preferredSubLanguages().get())
        mpv?.setOptionString("sub-delay", (subtitlePreferences.subtitlesDelay().get() / 1000.0).toString())
        mpv?.setOptionString("sub-speed", subtitlePreferences.subtitlesSpeed().get().toString())
        mpv?.setOptionString(
            "secondary-sub-delay",
            (subtitlePreferences.subtitlesSecondaryDelay().get() / 1000.0).toString(),
        )

        mpv?.setOptionString("sub-font", subtitlePreferences.subtitleFont().get())
        subtitlePreferences.overrideSubsASS().get().let {
            mpv?.setOptionString("sub-ass-override", it.value)
            if (it != SubtitleAssOverride.No) {
                mpv?.setOptionString("sub-ass-justify", "yes")
            }
        }
        mpv?.setOptionString("sub-font-size", subtitlePreferences.subtitleFontSize().get().toString())
        mpv?.setOptionString("sub-bold", if (subtitlePreferences.boldSubtitles().get()) "yes" else "no")
        mpv?.setOptionString("sub-italic", if (subtitlePreferences.italicSubtitles().get()) "yes" else "no")
        mpv?.setOptionString("sub-justify", subtitlePreferences.subtitleJustification().get().value)
        mpv?.setOptionString("sub-color", subtitlePreferences.textColorSubtitles().get().toColorHexString())
        mpv?.setOptionString(
            "sub-back-color",
            subtitlePreferences.backgroundColorSubtitles().get().toColorHexString(),
        )
        mpv?.setOptionString("sub-outline-color", subtitlePreferences.borderColorSubtitles().get().toColorHexString())
        mpv?.setOptionString("sub-outline-size", subtitlePreferences.subtitleBorderSize().get().toString())
        mpv?.setOptionString("sub-border-style", subtitlePreferences.borderStyleSubtitles().get().value)
        mpv?.setOptionString("sub-shadow-offset", subtitlePreferences.shadowOffsetSubtitles().get().toString())
        mpv?.setOptionString("sub-pos", subtitlePreferences.subtitlePos().get().toString())
        mpv?.setOptionString("sub-scale", subtitlePreferences.subtitleFontScale().get().toString())
    }
}

internal fun configuredOptionNames(config: String): Set<String> = config.lineSequence()
    .map { it.substringBefore('#').substringBefore('=').trim().removePrefix("--").removePrefix("no-") }
    .filter { it.isNotEmpty() }
    .toSet()

/** A retained player must forget the previous stream's proxy on a local or unproxied load. */
internal fun mpvHttpProxyOption(
    configured: Set<String>,
    url: String,
    proxyUrlFor: (String) -> String?,
): Pair<String, String>? {
    if ("http-proxy" in configured) return null
    return "http-proxy" to proxyUrlFor(url).orEmpty()
}
