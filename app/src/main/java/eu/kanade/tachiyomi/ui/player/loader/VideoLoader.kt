package eu.kanade.tachiyomi.ui.player.loader

import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.HosterState
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.getChangedAt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Selection is serialized on the player's main scope. Each episode owns its hoster requests.
 * Cancelling it prevents an old network response from taking over the new episode.
 */
internal class VideoLoader(
    private val scope: CoroutineScope,
    private val onSelected: (Video) -> Unit,
    private val onFailed: () -> Unit,
) {
    private val states = MutableStateFlow<List<HosterState>>(emptyList())
    val hosterState = states.asStateFlow()
    private val expanded = MutableStateFlow<List<Boolean>>(emptyList())
    val expandedState = expanded.asStateFlow()
    private val selection = MutableStateFlow(NONE)
    val selectedIndex = selection.asStateFlow()
    private var hosters: List<Hoster> = emptyList()
    private var source: AnimeSource? = null
    private var requested = NONE
    private var requests: CoroutineScope? = null
    private var autoSelect = true
    private var resolution: Job? = null
    private val permits = Semaphore(3)

    fun reset() {
        requests?.cancel()
        resolution?.cancel()
        requests = null
        resolution = null
        states.value = emptyList()
        expanded.value = emptyList()
        selection.value = NONE
        hosters = emptyList()
        source = null
        autoSelect = true
    }

    fun load(source: AnimeSource, hosters: List<Hoster>, preferred: Pair<Int, Int> = NONE) {
        reset()
        this.hosters = hosters
        this.source = source
        requested = preferred
        expanded.value = List(hosters.size) { true }
        states.value = hosters.mapIndexed { index, hoster ->
            if (hoster.lazy && index != preferred.first) {
                HosterState.Idle(hoster.hosterName)
            } else {
                HosterState.Loading(hoster.hosterName)
            }
        }
        val group = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
        requests = group
        // A preferred lazy hoster is an explicit request, so resolve it immediately.
        hosters.forEachIndexed { index, hoster ->
            if (!hoster.lazy || index == preferred.first) {
                group.launch { loadHoster(index) }
            }
        }
        if (hosters.all { it.lazy } && preferred.first !in hosters.indices) selectAvailable()
    }

    fun onHosterClicked(index: Int) {
        when (states.value.getOrNull(index)) {
            is HosterState.Ready -> expanded.replace(index, !expanded.value[index])
            is HosterState.Idle, is HosterState.Error -> {
                states.replace(index, HosterState.Loading(hosters[index].hosterName))
                requests?.launch { loadHoster(index) }
            }
            else -> Unit
        }
    }

    private suspend fun loadHoster(index: Int) {
        val hoster = hosters[index]
        val source = source ?: return
        val state = permits.withPermit { EpisodeLoader.loadHosterVideos(source, hoster, force = true) }
        states.replace(index, state)
        if (selection.value == NONE && autoSelect) selectAvailable()
    }

    private fun selectAvailable() {
        val (hostIndex, videoIndex) = requested
        val host = states.value.getOrNull(hostIndex)
        if (host is HosterState.Loading) return
        if (host is HosterState.Ready && videoIndex in host.videoList.indices) {
            requested = NONE
            select(hostIndex, videoIndex)
            return
        }

        val candidate = HosterLoader.selectBestVideo(states.value)
        val ready = states.value.getOrNull(candidate.first) as? HosterState.Ready
        if (states.value.any { it is HosterState.Loading } &&
            ready?.videoList?.getOrNull(candidate.second)?.preferred != true
        ) {
            return
        }
        if (ready != null) {
            select(candidate.first, candidate.second)
            return
        }
        val lazyIndex = states.value.indexOfFirst { it is HosterState.Idle }
        if (lazyIndex >= 0) {
            onHosterClicked(lazyIndex)
        } else {
            onFailed()
        }
    }

    fun select(hostIndex: Int, videoIndex: Int) {
        val host = states.value.getOrNull(hostIndex) as? HosterState.Ready ?: return
        val video = host.videoList.getOrNull(videoIndex) ?: return
        val old = selection.value
        if ((hostIndex to videoIndex) == old) return
        resolution?.cancel()
        val oldState = states.value.getOrNull(old.first) as? HosterState.Ready
        if (oldState?.videoState?.getOrNull(old.second) == Video.State.LoadVideo) {
            update(old, oldState.videoList[old.second], Video.State.Queue)
        }
        requested = NONE
        autoSelect = true
        val index = hostIndex to videoIndex
        selection.value = index
        update(index, video, Video.State.LoadVideo)
        resolution = requests?.launch {
            val resolved = HosterLoader.getResolvedVideo(source, video)
            if (resolved == null) {
                failed()
            } else {
                update(index, resolved, Video.State.Ready)
                onSelected(resolved)
            }
        }
    }

    fun failed(switchOnFailure: Boolean = true) {
        val index = selection.value
        val host = states.value.getOrNull(index.first) as? HosterState.Ready
        host?.videoList?.getOrNull(index.second)?.let {
            update(index, it, Video.State.Error(IllegalStateException("Video unavailable")))
        }
        selection.value = NONE
        autoSelect = switchOnFailure
        if (autoSelect) selectAvailable()
    }

    private fun update(index: Pair<Int, Int>, video: Video, state: Video.State) {
        val host = states.value.getOrNull(index.first) as? HosterState.Ready ?: return
        states.replace(index.first, host.getChangedAt(index.second, video, state))
    }

    private fun <T> MutableStateFlow<List<T>>.replace(index: Int, item: T) {
        value = value.toMutableList().apply { set(index, item) }
    }

    private companion object {
        val NONE = -1 to -1
    }
}
