package eu.kanade.tachiyomi.ui.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import androidx.core.content.ContextCompat
import eu.kanade.tachiyomi.ui.player.settings.GesturePreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** Activity-scoped focus, headset disconnection, and media transport controls. */
internal class PlayerAudio(
    private val context: Context,
    private val model: PlayerViewModel,
    private val stop: () -> Unit,
) : AutoCloseable {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val gestures = Injekt.get<GesturePreferences>()
    private val mediaSession = MediaSession(context, "PlayerActivity")
    private var closed = false
    private var active = false
    private var hasFocus = false
    private var resumeOnGain = false
    private var registered = false

    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build(),
        )
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener { change ->
            if (closed || !active) return@setOnAudioFocusChangeListener
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    hasFocus = false
                    resumeOnGain = false
                    model.pause()
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    resumeOnGain = resumeOnGain || model.paused == false
                    model.pause()
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    hasFocus = true
                    if (resumeOnGain) model.unpause()
                    resumeOnGain = false
                }
            }
        }.build()

    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!closed && active && intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                resumeOnGain = false
                model.pause()
            }
        }
    }

    fun start() {
        ContextCompat.registerReceiver(
            context,
            noisy,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        registered = true
        mediaSession.setCallback(
            object : MediaSession.Callback() {
                override fun onPlay() = transportPlay(true)
                override fun onPause() = transportPlay(false)
                override fun onStop() {
                    if (!closed && active) stop()
                }

                override fun onSeekTo(pos: Long) {
                    if (!closed && active) model.seekTo((pos / 1000).toInt())
                }

                override fun onSkipToPrevious() = transportSkip(true)
                override fun onSkipToNext() = transportSkip(false)
            },
        )
    }

    fun enter() {
        if (closed || active) return
        active = true
        mediaSession.isActive = true
        updatePlayback(model.mpv.getPropertyBoolean("pause") != false)
    }

    private fun transportPlay(play: Boolean) {
        if (closed || !active) return
        if (!play) resumeOnGain = false
        when (gestures.mediaPlayPauseGesture().get()) {
            SingleActionGesture.PlayPause -> if (play) model.unpause() else model.pause()
            SingleActionGesture.Custom -> model.mpv.command("keypress", CustomKeyCodes.MediaPlay.keyCode)
            else -> Unit
        }
    }

    private fun transportSkip(previous: Boolean) {
        if (closed || !active) return
        val gesture = if (previous) gestures.mediaPreviousGesture() else gestures.mediaNextGesture()
        when (gesture.get()) {
            SingleActionGesture.None -> Unit
            SingleActionGesture.Seek -> if (previous) model.leftSeek() else model.rightSeek()
            SingleActionGesture.PlayPause -> model.pauseUnpause()
            SingleActionGesture.Custom -> {
                val key = if (previous) CustomKeyCodes.MediaPrevious else CustomKeyCodes.MediaNext
                model.mpv.command("keypress", key.keyCode)
            }
            SingleActionGesture.Switch -> model.changeEpisode(previous)
        }
    }

    fun updateMetadata() {
        mediaSession.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, model.mediaTitle.value)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, model.animeTitle.value)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, (model.mpv.getPropertyInt("duration") ?: 0) * 1000L)
                .build(),
        )
    }

    fun updatePlayback(paused: Boolean) {
        if (closed || !active) return
        if (paused && hasFocus && !resumeOnGain) {
            manager.abandonAudioFocusRequest(focus)
            hasFocus = false
        }
        if (!paused && !hasFocus) {
            hasFocus = manager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (!hasFocus) {
                model.pause()
                return
            }
        }
        val state = if (paused) PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING
        val speed = if (paused) 0f else model.mpv.getPropertyFloat("speed") ?: 1f
        mediaSession.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_STOP or PlaybackState.ACTION_SEEK_TO or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SKIP_TO_NEXT,
                )
                .setState(state, model.positionMs(), speed)
                .build(),
        )
    }

    fun leave() {
        active = false
        mediaSession.isActive = false
        resumeOnGain = false
        if (hasFocus) manager.abandonAudioFocusRequest(focus)
        hasFocus = false
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            leave()
        } finally {
            try {
                if (registered) context.unregisterReceiver(noisy)
            } finally {
                try {
                    mediaSession.setCallback(null)
                } finally {
                    mediaSession.release()
                }
            }
        }
    }
}
