// The JNI package starts with the Kotlin keyword "is".
@file:Suppress("ktlint:standard:package-name")

package `is`.xyz.mpv

import android.content.Context
import android.util.AttributeSet
import android.view.SurfaceHolder
import androidx.annotation.MainThread
import coil3.imageLoader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import tachiyomi.core.common.util.system.MemoryTier

/** The JNI bindings, BaseMPVView and Utils are supplied by mpv-android-lib. */
abstract class MPVView(context: Context, attributes: AttributeSet?) : BaseMPVView(context, attributes) {
    private var session: MpvSession? = null
    private val surfaceAttached = MutableStateFlow(false)
    var isExiting = false

    @MainThread
    protected fun attachPlayer(
        player: MPV,
        observer: MPV.EventObserver?,
        logObserver: MPV.LogObserver?,
        owned: Boolean,
    ) {
        check(session == null) { "A player is already attached" }
        isExiting = false
        mpv = player
        val binding = MpvSession(player, observer, logObserver, owned)
        session = binding
        try {
            binding.observe()
            configurePlayer()
            // Asset preparation may have finished after SurfaceHolder's first callback.
            if (holder.surface.isValid) {
                surfaceCreated(holder)
                val frame = holder.surfaceFrame
                surfaceChanged(holder, 0, frame.width(), frame.height())
            }
        } catch (error: Throwable) {
            releasePlayer()
            throw error
        }
    }

    protected abstract fun configurePlayer()

    /** A local file can be ready before Compose adds this view to the window. */
    @MainThread
    internal suspend fun awaitSurface() {
        surfaceAttached.first { it }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (surfaceAttached.value || mpv?.isInitialized != true) return
        super.surfaceCreated(holder)
        surfaceAttached.value = true
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (!surfaceAttached.value) return
        surfaceAttached.value = false
        super.surfaceDestroyed(holder)
    }

    /** Ends playback immediately. Safe to call again when the window is detached. */
    @MainThread
    fun destroy() = releasePlayer(destroy = true)

    private fun releasePlayer(destroy: Boolean = false) {
        isExiting = true
        val binding = session ?: return
        session = null
        try {
            binding.release(destroy) { closing ->
                // Switching to a null output during playback can reinitialize the decoder.
                if (closing && mpv?.isInitialized == true) mpv?.command("stop")
                surfaceDestroyed(holder)
            }
        } finally {
            mpv = null
        }
    }

    override fun onDetachedFromWindow() {
        try {
            releasePlayer()
        } finally {
            super.onDetachedFromWindow()
        }
    }
}

/** A retained ViewModel may own the native player across multiple view lifetimes. */
internal class MpvSession(
    private val player: MPV,
    private val observer: MPV.EventObserver?,
    private val logObserver: MPV.LogObserver?,
    private val owned: Boolean,
) {
    private var released = false

    fun observe() {
        observer?.let(player::addObserver)
        logObserver?.let(player::addLogObserver)
    }

    fun release(destroy: Boolean, detachSurface: (closing: Boolean) -> Unit = {}) {
        if (released) return
        released = true
        val closing = owned || destroy
        try {
            observer?.let(player::removeObserver)
            logObserver?.let(player::removeLogObserver)
            detachSurface(closing)
        } finally {
            // MPV.close() cancels property flows and calls nativeDestroy().
            if (closing && player.isInitialized) player.close()
        }
    }
}

fun prepareMemoryForPlayback(context: Context) {
    if (MemoryTier.from(context) != MemoryTier.HIGH) {
        context.imageLoader.memoryCache?.clear()
    }
}

internal fun configureDemuxer(context: Context, setOption: (String, String) -> Unit) {
    setOption("demuxer-max-bytes", MemoryTier.mpvDemuxerMaxBytes(context).toString())
    setOption("demuxer-max-back-bytes", MemoryTier.mpvDemuxerMaxBackBytes(context).toString())
}
