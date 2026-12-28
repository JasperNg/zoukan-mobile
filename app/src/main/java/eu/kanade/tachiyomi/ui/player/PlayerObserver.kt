package eu.kanade.tachiyomi.ui.player

import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.MPVNode
import logcat.LogPriority
import logcat.logcat

internal class PlayerObserver(private val activity: PlayerActivity) : MPV.EventObserver, MPV.LogObserver {
    @Volatile
    var httpError: String? = null

    /** Native callbacks can already be queued when the activity detaches the observer. */
    private fun dispatch(action: PlayerActivity.() -> Unit) {
        activity.runOnUiThread { if (activity.active) activity.action() }
    }

    override fun eventProperty(property: String) {}
    override fun eventProperty(property: String, value: Long) {}
    override fun eventProperty(property: String, value: MPVNode) {}

    override fun eventProperty(property: String, value: Boolean) {
        when (property) {
            "pause" -> dispatch { onPlaybackChanged(value) }
            "eof-reached" -> if (value) dispatch { endFile() }
        }
    }

    override fun eventProperty(property: String, value: String) {
        if (property.startsWith("user-data/aniyomi/") && value.isNotEmpty()) {
            dispatch { onLuaInvocation(property, value) }
        }
    }

    override fun eventProperty(property: String, value: Double) {
        if (property == "video-params/aspect") dispatch { onAspectChanged() }
    }

    override fun event(eventId: Int, data: MPVNode) = dispatch { event(eventId, data) }

    override fun logMessage(prefix: String, level: Int, text: String) {
        if (level <= MPV.mpvLogLevel.MPV_LOG_LEVEL_ERROR && text.startsWith(TRACK_LOAD_FAILURE)) {
            val url = text.removePrefix(TRACK_LOAD_FAILURE).trim().removeSuffix(".")
            dispatch { onTrackLoadedFailure(url) }
        }
        if (text.contains("HTTP error")) httpError = text.substringAfter("HTTP error").trim().let { "HTTP error $it" }
        if (level <= MPV.mpvLogLevel.MPV_LOG_LEVEL_WARN) {
            val priority = if (level <= MPV.mpvLogLevel.MPV_LOG_LEVEL_ERROR) LogPriority.ERROR else LogPriority.WARN
            logcat("mpv/$prefix", priority) { text }
        }
    }

    private companion object {
        const val TRACK_LOAD_FAILURE = "Can not open external file "
    }
}
