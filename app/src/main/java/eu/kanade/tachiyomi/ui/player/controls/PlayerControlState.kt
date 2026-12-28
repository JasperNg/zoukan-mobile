package eu.kanade.tachiyomi.ui.player.controls

/** Capabilities for the current file. A local clip has no episode queue or network quality picker. */
internal data class PlayerControlState(
    val visible: Boolean,
    val locked: Boolean,
    val loading: Boolean,
    val showSeekOnGesture: Boolean,
    val episodeCount: Int,
    val episodeIndex: Int,
    val online: Boolean,
    val supportsPip: Boolean,
    val introSeconds: Int,
    val chapterAction: String?,
    val primaryHandlesIntro: Boolean = false,
) {
    val showButtons = visible && !locked
    val showUnlock = visible && locked
    val showSeekBar = (visible || showSeekOnGesture) && !locked
    val showEpisodeList = episodeIndex in 0 until episodeCount
    val hasPrevious = showEpisodeList && episodeIndex > 0
    val hasNext = showEpisodeList && episodeIndex < episodeCount - 1
    val showQuality = online && showEpisodeList
    val canEnterPip = supportsPip && !loading
    val showPrimary = !loading && !(primaryHandlesIntro && chapterAction != null)
    val skipLabel = when {
        loading -> null
        chapterAction != null -> chapterAction
        primaryHandlesIntro || introSeconds <= 0 -> null
        else -> "+${introSeconds}s"
    }
}
