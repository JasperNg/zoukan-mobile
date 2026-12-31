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
 * Code is a mix between PlayerViewModel from mpvKt and the former
 * PlayerViewModel from Aniyomi.
 */

package eu.kanade.tachiyomi.ui.player

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import animiru.feature.mpvfiles.MpvConfig
import com.yubyf.truetypeparser.TTFFile
import dev.icerock.moko.resources.StringResource
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.ChapterType
import eu.kanade.tachiyomi.animesource.model.TimeStamp
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.ui.player.controls.components.IndexedSegment
import eu.kanade.tachiyomi.ui.player.domain.AudioManager
import eu.kanade.tachiyomi.ui.player.domain.BrightnessManager
import eu.kanade.tachiyomi.ui.player.domain.TrackSelect
import eu.kanade.tachiyomi.ui.player.loader.EpisodeLoader
import eu.kanade.tachiyomi.ui.player.loader.PlayerLibrary
import eu.kanade.tachiyomi.ui.player.loader.VideoLoader
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.AudioPreferences
import eu.kanade.tachiyomi.ui.player.settings.GesturePreferences
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import eu.kanade.tachiyomi.ui.player.utils.AniSkipApi
import eu.kanade.tachiyomi.ui.player.utils.ChapterUtils
import eu.kanade.tachiyomi.ui.player.utils.ChapterUtils.Companion.getStringRes
import eu.kanade.tachiyomi.util.storage.DiskUtil
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.MPVNode
import `is`.xyz.mpv.Utils
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import logcat.LogPriority
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.custombuttons.model.CustomButton
import tachiyomi.anime.domain.episode.interactor.UpdateEpisode
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.episode.model.EpisodeUpdate
import tachiyomi.anime.domain.manga.model.AnimeUpdate
import tachiyomi.anime.domain.manga.repository.MangaRepository
import tachiyomi.anime.domain.track.interactor.GetTracks
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.launchNonCancellable
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

class PlayerViewModel(
    private val context: Application,
    val mpv: MPV,
) : AndroidViewModel(context) {
    private val json: Json = Injekt.get()
    internal val playerPreferences: PlayerPreferences = Injekt.get()
    private val audioPreferences: AudioPreferences = Injekt.get()
    private val subtitlePreferences: SubtitlePreferences = Injekt.get()
    private val gesturePreferences: GesturePreferences = Injekt.get()
    private val trackSelect = TrackSelect(subtitlePreferences, audioPreferences)
    private val audioManager = AudioManager(context)
    private val brightnessManager = BrightnessManager(context)
    private val uiPreferences = Injekt.get<UiPreferences>()
    internal val relativeTime = uiPreferences.relativeTime.get()
    internal val dateFormat = uiPreferences.dateFormat.get()
    internal val buttons = PlayerButtons()
    private val downloads = PlayerDownloadBridge.get()
    private val progress = lazy { PlayerProgressStore(downloads = downloads) }
    private val eventChannel = Channel<Event>(Channel.BUFFERED)
    val eventFlow = eventChannel.receiveAsFlow()

    private var library: PlayerLibrary? = null
    private var episodeJob: Job? = null
    private var aniSkipJob: Job? = null
    private var trackTimeout: Job? = null
    private var fileReady = false
    private var lastSkipChapter: ChapterNode? = null
    private var incognitoMode = false
    private var pausedAfterLoad = false
    private var startPosition = 0L
    private var lastCheckpoint = 0L
    private var lastProgressTime = 0L
    private var watchedMs = 0L
    private var changed = false
    private var visible = true

    private val loader = VideoLoader(
        viewModelScope,
        onSelected = ::onVideoSelected,
        onFailed = { reportLoadError(ExceptionWithStringResource("Video unavailable", AYMR.strings.no_available_videos)) },
    )
    val hosterState = loader.hosterState
    val hosterExpandedList = loader.expandedState
    val selectedHosterVideoIndex = loader.selectedIndex
    private val _isLoadingHosters = MutableStateFlow(true)
    val isLoadingHosters = _isLoadingHosters.asStateFlow()
    private val _currentVideo = MutableStateFlow<Video?>(null)
    val currentVideo = _currentVideo.asStateFlow()

    private val _isStopped = MutableStateFlow(false)
    val isStopped = _isStopped.asStateFlow()

    private val _currentPlaylist = MutableStateFlow<ImmutableList<Episode>>(persistentListOf())
    val currentPlaylist = _currentPlaylist.asStateFlow()

    private val _currentEpisodeIndex = MutableStateFlow(-1)
    val currentEpisodeIndex = _currentEpisodeIndex.asStateFlow()

    private val _currentEpisode = MutableStateFlow<Episode?>(null)
    val currentEpisode = _currentEpisode.asStateFlow()

    private val _currentAnime = MutableStateFlow<Anime?>(null)
    val currentAnime = _currentAnime.asStateFlow()

    /**
     * The anime loaded in the player. It can be null when instantiated for a short time.
     */
    val anime: Anime?
        get() = currentAnime.value

    private val _currentSource = MutableStateFlow<AnimeSource?>(null)
    val currentSource = _currentSource.asStateFlow()

    private val _isEpisodeOnline = MutableStateFlow(false)
    val isEpisodeOnline = _isEpisodeOnline.asStateFlow()

    private val _isLoadingEpisode = MutableStateFlow(false)
    val isLoadingEpisode = _isLoadingEpisode.asStateFlow()

    val mediaTitle = MutableStateFlow("")
    val animeTitle = MutableStateFlow("")

    val hasLoadedTracks = MutableStateFlow(false)
    val hasLoadedSubs = MutableStateFlow(false)
    val hasLoadedAudio = MutableStateFlow(false)

    private val _externalSubtitleTracks = MutableStateFlow<List<VideoTrack.External>>(emptyList())
    val externalSubtitleTracks = _externalSubtitleTracks.asStateFlow()

    private val _externalAudioTracks = MutableStateFlow<List<VideoTrack.External>>(emptyList())
    val externalAudioTracks = _externalAudioTracks.asStateFlow()
    private val netflixTimeout = MutableStateFlow<Int?>(null)

    // Start mpvKt

    private val _customButtons = MutableStateFlow<ImmutableList<CustomButton>>(persistentListOf())
    val customButtons = _customButtons.asStateFlow()

    private val _primaryButtonTitle = MutableStateFlow("")
    val primaryButtonTitle = _primaryButtonTitle.asStateFlow()

    private val _primaryButton = MutableStateFlow<CustomButton?>(null)
    val primaryButton = _primaryButton.asStateFlow()

    val paused by mpv.propFlow<Boolean>("pause").collectAsState(viewModelScope)
    val pos by mpv.propFlow<Int>("time-pos").collectAsState(viewModelScope)
    val duration by mpv.propFlow<Int>("duration").collectAsState(viewModelScope)

    val currentVolume = MutableStateFlow(audioManager.getVolume())
    private val volumeBoostCap by mpv.propFlow<Int>("volume-max").collectAsState(viewModelScope)

    // Decode a native track list once, then share it with both selectors and the initial selection.
    private val embeddedTracks = MutableStateFlow<List<TrackNode>>(emptyList())
    val subtitleTracks = embeddedTracks.map { tracks -> tracks.filter { it.isSubtitle }.toImmutableList() }
    val audioTracks = embeddedTracks.map { tracks -> tracks.filter { it.isAudio }.toImmutableList() }

    val chapters = mpv.propFlow<MPVNode>("chapter-list")
        .map { node -> node.decodeList<ChapterNode>(json).map { it.toSegment() }.toImmutableList() }

    private val _skipIntroText = MutableStateFlow<String?>(null)
    val skipIntroText = _skipIntroText.asStateFlow()

    private val _controlsShown = MutableStateFlow(!playerPreferences.hideControls().get())
    val controlsShown = _controlsShown.asStateFlow()
    private val _seekBarShown = MutableStateFlow(true)
    val seekBarShown = _seekBarShown.asStateFlow()
    private val _areControlsLocked = MutableStateFlow(false)
    val areControlsLocked = _areControlsLocked.asStateFlow()

    val playerUpdate = MutableStateFlow<PlayerUpdates>(PlayerUpdates.None)
    val isBrightnessSliderShown = MutableStateFlow(false)
    val isVolumeSliderShown = MutableStateFlow(false)
    val currentBrightness = MutableStateFlow(brightnessManager.getCurrentBrightness())

    val sheetShown = MutableStateFlow(Sheets.None)
    val panelShown = MutableStateFlow(Panels.None)
    val dialogShown = MutableStateFlow<Dialogs>(Dialogs.None)
    private val _dismissSheet = MutableStateFlow(false)
    val dismissSheet = _dismissSheet.asStateFlow()

    // Pair(startingPosition, seekAmount)
    val gestureSeekAmount = MutableStateFlow<Pair<Int, Int>?>(null)

    private val _seekText = MutableStateFlow<String?>(null)
    val seekText = _seekText.asStateFlow()
    private val _doubleTapSeekAmount = MutableStateFlow(0)
    val doubleTapSeekAmount = _doubleTapSeekAmount.asStateFlow()
    private val _isSeekingForwards = MutableStateFlow(false)
    val isSeekingForwards = _isSeekingForwards.asStateFlow()

    private var timerJob: Job? = null
    private val _remainingTime = MutableStateFlow(0)
    val remainingTime = _remainingTime.asStateFlow()

    private val _fontList = MutableStateFlow<ImmutableList<String>>(persistentListOf())
    val fontList = _fontList.asStateFlow()

    init {
        // Parsing every installed font competes with the initial decoder and demuxer allocation.
        viewModelScope.launchIO {
            combine(panelShown, subtitlePreferences.subtitleSystemFonts.changes()) { panel, system ->
                system.takeIf { panel == Panels.SubtitleSettings }
            }.filterNotNull().distinctUntilChanged().collectLatest { system ->
                _fontList.value = fetchFonts(system).toPersistentList()
            }
        }

        mpv.propFlow<Int>("time-pos")
            .filterNotNull()
            .onEach(::onSecondReached)
            .launchIn(viewModelScope)

        mpv.propFlow<Int>("chapter")
            .onEach(::onChapterChanged)
            .launchIn(viewModelScope)

        mpv.propFlow<MPVNode>("sid")
            .onEach { onSubtitleTrackSelectChange() }
            .launchIn(viewModelScope)

        mpv.propFlow<MPVNode>("secondary-sid")
            .onEach { onSubtitleTrackSelectChange() }
            .launchIn(viewModelScope)

        mpv.propFlow<MPVNode>("aid")
            .onEach { onAudioTrackSelectChange() }
            .launchIn(viewModelScope)

        mpv.propFlow<Long>("user-data/current-anime/intro-length")
            .filterNotNull()
            .onEach(::setAnimeSkipIntroLength)
            .launchIn(viewModelScope)

        mpv.propFlow<MPVNode>("track-list")
            .filterNotNull()
            .onEach { onTrackListChanged(it) }
            .launchIn(viewModelScope)

        viewModelScope.launch {
            try {
                buttons.observe().collectLatest(::setCustomButtons)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logcat(LogPriority.ERROR, error) { "Could not load custom buttons" }
            }
        }
    }

    private fun setCustomButtons(buttons: List<CustomButton>) {
        val primary = buttons.firstOrNull { it.isFavorite }
        if (primary != _customButtons.value.firstOrNull { it.isFavorite }) {
            _primaryButton.value = primary
            _primaryButtonTitle.value = primary?.name.orEmpty()
        }
        _customButtons.value = buttons.toPersistentList()
        mpv.setPropertyString(BUTTONS_PROPERTY, buttonScripts(buttons))
    }

    internal fun open(request: PlayerRequest, restoredPosition: Long? = null, paused: Boolean = false) {
        beginEpisode()
        library = null
        _currentAnime.value = null
        _currentEpisode.value = null
        _currentSource.value = null
        _currentPlaylist.value = persistentListOf()
        _currentEpisodeIndex.value = -1
        _isEpisodeOnline.value = false
        animeTitle.value = ""
        mediaTitle.value = ""
        pausedAfterLoad = paused
        episodeJob = viewModelScope.launch {
            try {
                when (request) {
                    is PlayerRequest.Local -> {
                        val title = request.title.orEmpty()
                        mediaTitle.value = title
                        startPosition = restoredPosition ?: 0L
                        _isLoadingHosters.value = false
                        setMediaProperties()
                        onVideoSelected(Video(request.uri, title, initialized = true))
                    }
                    is PlayerRequest.Library -> {
                        val loaded = PlayerLibrary.load(request.animeId, request.episodeId, playerPreferences, downloads)
                        library = loaded
                        _currentAnime.value = loaded.anime
                        animeTitle.value = loaded.anime.title
                        _currentPlaylist.value = loaded.episodes.toPersistentList()
                        loadEpisode(request, restoredPosition)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                reportLoadError(error)
            }
        }
    }

    private fun beginEpisode() {
        saveCurrentEpisodeWatchingProgress()
        episodeJob?.cancel()
        aniSkipJob?.cancel()
        trackTimeout?.cancel()
        loader.reset()
        clearTracks()
        fileReady = false
        changed = false
        watchedMs = 0L
        lastProgressTime = 0L
        lastCheckpoint = 0L
        startPosition = 0L
        _currentVideo.value = null
        _isStopped.value = false
        clearSkipAction()
        _isLoadingEpisode.value = true
        _isLoadingHosters.value = true
        pausedAfterLoad = false
        mpv.setPropertyBoolean("pause", true)
        sheetShown.value = Sheets.None
        panelShown.value = Panels.None
        dialogShown.value = Dialogs.None
    }

    fun switchTo(episodeId: Long) {
        val animeId = anime?.id ?: return
        if (episodeId == currentEpisode.value?.id || currentPlaylist.value.none { it.id == episodeId }) return
        beginEpisode()
        episodeJob = viewModelScope.launch {
            try {
                loadEpisode(PlayerRequest.Library(animeId, episodeId), null)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                reportLoadError(error)
            }
        }
    }

    private suspend fun loadEpisode(request: PlayerRequest.Library, restoredPosition: Long?) {
        val library = checkNotNull(library)
        val episode = currentPlaylist.value.first { it.id == request.episodeId }
        val source = library.sourceOf(episode)
        _currentEpisode.value = episode
        _currentSource.value = source
        incognitoMode = source.isPrivatePlayback()
        mediaTitle.value = episode.name
        _currentEpisodeIndex.value = currentPlaylist.value.indexOfFirst { it.id == episode.id }
        startPosition = restoredPosition ?: episode.resumePosition(playerPreferences.preserveWatchingPosition().get())
        setMediaProperties()
        val hosters = request.hosters?.takeUnless { list ->
            library.downloadedOnly || list.any { it.videoList?.any { video -> video.isLocalFile() } == true }
        } ?: library.hostersFor(episode, downloads)
        if (hosters.isEmpty()) {
            if (library.downloadedOnly) throw ExceptionWithStringResource("Missing download", AYMR.strings.episode_not_found)
            throw ExceptionWithStringResource("No hosters", AYMR.strings.no_hosters)
        }
        _isEpisodeOnline.value = source is AnimeHttpSource &&
            hosters.any { host -> host.videoList?.any { !it.isLocalFile() } != false }
        _isLoadingHosters.value = false
        loader.load(source, hosters, request.hostIndex to request.videoIndex)
    }

    private fun setMediaProperties() {
        mpv.setPropertyString("user-data/current-anime/anime-title", animeTitle.value)
        mpv.setPropertyString("user-data/current-anime/parent-title", library?.parentTitle.orEmpty())
        mpv.setPropertyString("user-data/current-anime/category", library?.categories.orEmpty())
        mpv.setPropertyString("user-data/current-anime/episode-title", mediaTitle.value)
        mpv.setPropertyDouble("user-data/current-anime/episode-number", currentEpisode.value?.episodeNumber ?: 0.0)
        mpv.setPropertyInt("user-data/current-anime/intro-length", getAnimeSkipIntroLength())
    }

    private fun onVideoSelected(video: Video) {
        if (fileReady) {
            startPosition = positionMs()
            pausedAfterLoad = paused == true
        }
        aniSkipJob?.cancel()
        trackTimeout?.cancel()
        _isLoadingEpisode.value = true
        _isStopped.value = false
        fileReady = false
        clearSkipAction()
        clearTracks()
        mpv.setPropertyBoolean("pause", true)
        _currentVideo.value = video
        // StateFlow retains the previous instance when two hosters resolve to equal videos.
        eventChannel.trySend(Event.SetVideo(checkNotNull(_currentVideo.value), startPosition))
        if (sheetShown.value == Sheets.QualityTracks) dismissSheet()
    }

    private fun reportLoadError(error: Throwable) {
        _isLoadingEpisode.value = false
        _isLoadingHosters.value = false
        eventChannel.trySend(Event.SetVideoLoadError(error))
    }

    fun onHosterClicked(index: Int) = loader.onHosterClicked(index)

    fun onVideoClicked(hosterIndex: Int, videoIndex: Int) = loader.select(hosterIndex, videoIndex)

    fun onPlaybackError(error: Throwable) {
        val video = _currentVideo.value ?: return
        if (fileReady) {
            saveCurrentEpisodeWatchingProgress()
            startPosition = positionMs()
        }
        aniSkipJob?.cancel()
        trackTimeout?.cancel()
        _currentVideo.value = null
        fileReady = false
        val source = currentSource.value
        val episode = currentEpisode.value
        val library = library
        if (video.isLocalFile() && library != null && episode != null && source != null) {
            // A file can disappear between lookup and MPV opening it. Preserve startPosition on fallback.
            episodeJob = viewModelScope.launch {
                try {
                    val missing = downloads.confirmedMissing(source, library.ownerOf(episode), episode)
                    if (!missing) {
                        handlePlaybackFailure(error)
                    } else if (library.downloadedOnly) {
                        reportLoadError(ExceptionWithStringResource("Missing download", AYMR.strings.episode_not_found))
                    } else {
                        _isLoadingEpisode.value = true
                        val hosters = EpisodeLoader.streamHosters(episode, source)
                        if (hosters.isEmpty()) throw ExceptionWithStringResource("No hosters", AYMR.strings.no_hosters)
                        _isEpisodeOnline.value = source is AnimeHttpSource
                        loader.load(source, hosters)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    reportLoadError(failure)
                }
            }
        } else {
            handlePlaybackFailure(error)
        }
    }

    private fun handlePlaybackFailure(error: Throwable) {
        if (currentSource.value == null) {
            reportLoadError(error)
        } else if (playerPreferences.switchOnFailure().get()) {
            _isLoadingEpisode.value = true
            loader.failed()
        } else {
            loader.failed(switchOnFailure = false)
            _isLoadingEpisode.value = false
            _isStopped.value = true
            showSheet(Sheets.QualityTracks)
        }
    }

    fun changeEpisode(previous: Boolean, autoPlay: Boolean = false) {
        val episode = currentPlaylist.value.adjacentEpisode(currentEpisode.value?.id, previous)
        if (episode != null) {
            eventChannel.trySend(Event.ChangeEpisode(episode.id, autoPlay))
        } else if (!autoPlay) {
            val message = if (previous) AYMR.strings.no_prev_episode else AYMR.strings.no_next_episode
            eventChannel.trySend(Event.ShowToast(message))
        }
    }

    fun showEpisodeListDialog() {
        if (currentPlaylist.value.isNotEmpty()) showDialog(Dialogs.EpisodeList)
    }

    fun onFileLoaded() {
        fileReady = true
        mpv.getPropertyNode("track-list")?.let(::onTrackListChanged)
        // A failed remote subtitle must never leave the entire file paused indefinitely.
        onChapterChanged(mpv.getPropertyInt("chapter"))
        if (isLoadingEpisode.value) {
            trackTimeout = viewModelScope.launch {
                delay(10_000)
                hasLoadedSubs.value = true
                hasLoadedAudio.value = true
                checkFileLoaded()
            }
        }
        if (introSkipEnabled && playerPreferences.aniSkipEnabled().get() &&
            !(playerPreferences.disableAniSkipOnChapters().get() && getChapterCount() > 0)
        ) {
            aniSkipJob = viewModelScope.launch {
                try {
                    val length = mpv.getPropertyInt("duration") ?: return@launch
                    withIOContext { aniSkipResponse(length) }?.let(::addTimestamps)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    logcat(LogPriority.WARN, error) { "Could not fetch skip times" }
                }
            }
        }
    }

    fun setVisible(value: Boolean) {
        visible = value
        if (value) {
            checkFileLoaded()
        } else {
            saveCurrentEpisodeWatchingProgress()
            lastProgressTime = 0
            if (fileReady) pause()
        }
    }

    fun positionMs(): Long = if (fileReady) {
        mpv.getPropertyDouble("time-pos")?.times(1000)?.toLong() ?: startPosition
    } else {
        startPosition
    }

    fun onEndOfFile() {
        if (!fileReady || isLoadingEpisode.value) return
        val total = mpv.getPropertyDouble("duration")?.times(1000)?.toLong() ?: 0L
        if (total > 0) recordProgress(total, total)
        saveCurrentEpisodeWatchingProgress()
        if (playerPreferences.autoplayEnabled().get()) changeEpisode(previous = false, autoPlay = true)
    }

    private fun onSecondReached(position: Int) {
        if (!fileReady || isLoadingEpisode.value) return
        netflixTimeout.value?.let {
            if (it > 1) {
                netflixTimeout.value = it - 1
            } else {
                netflixTimeout.value = null
                onSkipIntro()
            }
        }
        val length = mpv.getPropertyDouble("duration") ?: return
        recordProgress(position * 1000L, (length * 1000).toLong())
    }

    private fun recordProgress(positionMs: Long, durationMs: Long) {
        val episode = currentEpisode.value ?: return
        if (incognitoMode || durationMs <= 0 || positionMs < 0) return
        val update = episode.progressAt(positionMs, durationMs, playerPreferences.progressPreference().get())
        val justCompleted = update.seen && !episode.seen
        val now = SystemClock.elapsedRealtime()
        if (lastProgressTime > 0 && paused == false) {
            watchedMs += (now - lastProgressTime).coerceIn(0, 3000)
        }
        lastProgressTime = now
        changed = changed || update != episode
        _currentEpisode.value = update
        if (justCompleted || now - lastCheckpoint >= 5000) saveCurrentEpisodeWatchingProgress(justCompleted)
    }

    fun saveCurrentEpisodeWatchingProgress(justCompleted: Boolean = false) {
        val episode = currentEpisode.value ?: return
        val anime = anime ?: return
        if (incognitoMode || !changed) return
        updatePlaylistEpisode(episode)
        progress.value.save(anime, episode, justCompleted, watchedMs, library?.ownerOf(episode) ?: anime)
        changed = false
        watchedMs = 0
        lastCheckpoint = SystemClock.elapsedRealtime()
    }

    private fun updatePlaylistEpisode(episode: Episode) {
        _currentPlaylist.update { episodes ->
            val index = currentEpisodeIndex.value.takeIf { episodes.getOrNull(it)?.id == episode.id }
                ?: episodes.indexOfFirst { it.id == episode.id }
            if (index < 0) episodes else episodes.toPersistentList().replacingAt(index, episode)
        }
    }

    fun bookmarkEpisode(episodeId: Long?, bookmarked: Boolean) {
        changeMark(episodeId, bookmark = bookmarked)
    }

    fun fillermarkEpisode(episodeId: Long?, fillermarked: Boolean) {
        changeMark(episodeId, filler = fillermarked)
    }

    private fun changeMark(id: Long?, bookmark: Boolean? = null, filler: Boolean? = null) {
        val episode = currentEpisode.value?.takeIf { it.id == id }
            ?: currentPlaylist.value.firstOrNull { it.id == id } ?: return
        val updated = episode.copy(bookmark = bookmark ?: episode.bookmark, fillermark = filler ?: episode.fillermark)
        if (episode.id == currentEpisode.value?.id) _currentEpisode.value = updated
        updatePlaylistEpisode(updated)
        viewModelScope.launchNonCancellable {
            Injekt.get<UpdateEpisode>().await(EpisodeUpdate(episode.id, bookmark = bookmark, fillermark = filler))
        }
    }

    override fun onCleared() {
        // Disposing a pending drag can deliver a final cancellation callback after the
        // activity clears this store. It must not resume a player that is being destroyed.
        visible = false
        fileReady = false
        try {
            saveCurrentEpisodeWatchingProgress()
        } finally {
            if (progress.isInitialized()) progress.value.close()
            eventChannel.close()
            super.onCleared()
        }
    }

    /**
     * Starts a sleep timer/cancels the current timer if [seconds] is less than 1.
     */
    fun startTimer(seconds: Int) {
        timerJob?.cancel()
        _remainingTime.value = seconds
        if (seconds < 1) return
        timerJob = viewModelScope.launch {
            for (time in seconds downTo 1) {
                _remainingTime.value = time
                delay(1000)
            }
            _remainingTime.value = 0
            mpv.setPropertyBoolean("pause", true)
            eventChannel.send(Event.ShowToast(AYMR.strings.toast_sleep_timer_ended))
        }
    }

    private fun fetchFonts(includeSystemFonts: Boolean): List<String> {
        val fontFiles = mutableListOf(subtitlePreferences.subtitleFont().defaultValue())

        val fontDirectories = buildList {
            val useUserFiles = Injekt.get<AdvancedPlayerPreferences>().mpvUserFiles().get()
            add(MpvConfig.directory(context.filesDir, useUserFiles).resolve("fonts"))
            if (includeSystemFonts) {
                add(File("/system/fonts/"))
                add(File("/product/fonts/"))
            }
        }

        for (dir in fontDirectories) {
            if (dir.exists() && dir.isDirectory) {
                val files = dir.listFiles()
                files?.filter { file ->
                    file.isFile && file.name.lowercase().matches(FONT_EXTENSION_REGEX)
                }?.forEach { file ->
                    try {
                        fontFiles.add(file.inputStream().use { s -> TTFFile.open(s) }.families.values.first())
                    } catch (_: Exception) { }
                }
            }
        }

        return fontFiles.distinct()
    }

    private fun clearTracks() {
        embeddedTracks.value = emptyList()
        hasLoadedTracks.update { _ -> false }

        clearLoadedTrackStates()

        _externalAudioTracks.update { _ -> emptyList() }
        _externalSubtitleTracks.update { _ -> emptyList() }
    }

    /**
     * `hasLoadedSubs`/`hasLoadedAudio` only ever move false -> true, so they have to be cleared
     * whenever a new file starts loading. Otherwise the next file inherits the previous one's
     * "tracks are ready" state and [checkFileLoaded] releases the pause before this file's
     * external subs/audio have been fetched.
     */
    private fun clearLoadedTrackStates() {
        hasLoadedSubs.update { _ -> false }
        hasLoadedAudio.update { _ -> false }
    }

    /**
     * When all subtitle/audio tracks are loaded, select the preferred one based on preferences,
     * or select the first one in the list if trackSelect fails.
     */
    private fun onTrackListChanged(node: MPVNode) {
        if (!fileReady) return
        val tracks = node.decodeList<TrackNode>(json).ifEmpty { return }
        embeddedTracks.value = tracks.filterNot { it.title?.startsWith(VideoTrack.TRACK_TITLE_TAG) == true }
        if (hasLoadedTracks.value) {
            onTrackAdded(tracks)
        } else {
            hasLoadedTracks.update { _ -> true }
            onTracksLoaded(tracks)
        }
    }

    private fun onTrackAdded(tracks: List<TrackNode>) {
        val externalSubtitle = tracks.filter {
            it.isSubtitle && it.title?.startsWith(VideoTrack.TRACK_TITLE_TAG) == true
        }
        val externalAudio = tracks.filter {
            it.isAudio && it.title?.startsWith(VideoTrack.TRACK_TITLE_TAG) == true
        }

        externalSubtitle.forEach { track ->
            val idx = track.title?.substringAfter("=")?.toIntOrNull() ?: return@forEach
            val external = externalSubtitleTracks.value
                .getOrNull(idx) ?: return@forEach

            if (external.id != null) {
                // External subtitle has already been added
                return@forEach
            }

            updateSubtitleTrackAt(idx) {
                it.copy(id = track.id, state = TrackState.Loaded)
            }
            selectSubById(track.id)
            hasLoadedSubs.update { _ -> true }
            checkFileLoaded()
        }

        externalAudio.forEach { track ->
            val idx = track.title?.substringAfter("=")?.toIntOrNull() ?: return@forEach
            val external = externalAudioTracks.value
                .getOrNull(idx) ?: return@forEach

            if (external.id != null) {
                // External audio has already been added
                return@forEach
            }

            updateAudioTrackAt(idx) {
                it.copy(id = track.id, state = TrackState.Loaded)
            }
            selectAudioById(track.id)
            hasLoadedAudio.update { _ -> true }
            checkFileLoaded()
        }
    }

    /**
     * Called when embedded tracks are first loaded
     */
    private fun onTracksLoaded(tracks: List<TrackNode>) {
        // Drop whatever selection mpv carried over from the previous file before choosing this
        // file's tracks, instead of calling `selectAudio`/`selectSub` with a `force` flag:
        // selectSubById()/selectAudioById() toggle a track off when it is already the selected
        // one, so a carried-over id would turn the track below off instead of on -- as would the
        // onTrackAdded() selections that follow each `sub-add`/`audio-add` for this file.
        //
        // This has to happen here, on the file whose tracks are being selected, and not before
        // the `loadfile`: these properties change the `selected` field of the *outgoing* file's
        // track list, so mpv emits a `track-list` event for it that races the `loadfile`. Losing
        // that race routes the outgoing file's tracks into this function while hasLoadedTracks is
        // still false, and the new file's own list then arrives at onTrackAdded() and never gets
        // a preferred-track selection at all.
        mpv.setPropertyBoolean("sid", false)
        mpv.setPropertyBoolean("secondary-sid", false)
        mpv.setPropertyBoolean("aid", false)

        val embeddedSubs = tracks.filter { it.isSubtitle }
        val embeddedAudio = tracks.filter { it.isAudio }
        val externalSubs = currentVideo.value?.subtitleTracks.orEmpty().distinctBy { it.url }
            .mapIndexed { idx, track -> VideoTrack.External(track, idx) }
        val externalAudio = currentVideo.value?.audioTracks.orEmpty().distinctBy { it.url }
            .mapIndexed { idx, track -> VideoTrack.External(track, idx) }

        _externalSubtitleTracks.update { _ -> externalSubs }
        _externalAudioTracks.update { _ -> externalAudio }

        val preferredSubtitle = trackSelect.getPreferredTrackIndex(
            tracks = embeddedSubs.map { VideoTrack.Internal(it) } + externalSubs,
            subtitle = true,
        )
        if (preferredSubtitle == null) {
            hasLoadedSubs.update { _ -> true }
        } else {
            selectSub(preferredSubtitle)
        }

        val preferredAudio = trackSelect.getPreferredTrackIndex(
            tracks = embeddedAudio.map { VideoTrack.Internal(it) } + externalAudio,
            subtitle = false,
        )
        if (preferredAudio == null) {
            hasLoadedAudio.update { _ -> true }
        } else {
            selectAudio(preferredAudio)
        }

        // Nothing is waiting on an external track when neither branch above started a load, and
        // `track-list` can arrive after `file-loaded`, so this is the last chance to release the
        // episode-loading state. No-op while an external sub/audio load is still pending.
        checkFileLoaded()
    }

    fun addAudio(uri: Uri) = addTrack(uri, "audio-add")

    fun addSubtitle(uri: Uri) = addTrack(uri, "sub-add")

    private fun addTrack(uri: Uri, command: String) {
        if (!fileReady) return
        try {
            // Query the name before detaching a descriptor, so a failed query cannot leak it.
            val name = if (uri.scheme == "content") uri.getFileName(context) else null
            val path = uri.toString().resolveForMpv(context)
            if (name == null) mpv.command(command, path, "cached") else mpv.command(command, path, "cached", name)
        } catch (error: Exception) {
            logcat(LogPriority.WARN, error) { "Unable to open media track" }
            eventChannel.trySend(Event.ShowToast(MR.strings.unknown_error))
        }
    }

    private fun loadExternalTrack(command: String, track: VideoTrack.External) {
        try {
            val path = track.data.url.resolveForMpv(context)
            mpv.command(command, path, "auto", "${VideoTrack.TRACK_TITLE_TAG}=${track.index}")
        } catch (error: Exception) {
            logcat(LogPriority.WARN, error) { "Unable to open external track" }
            onTrackLoadedFailure(track.data.url)
        }
    }

    fun selectSub(track: VideoTrack) {
        when (track) {
            is VideoTrack.External -> {
                if (track.id == null) {
                    updateSubtitleTrackAt(track.index) {
                        it.copy(state = TrackState.Loading)
                    }
                    loadExternalTrack("sub-add", track)
                } else {
                    selectSubById(track.id)
                    hasLoadedSubs.update { _ -> true }
                    checkFileLoaded()
                }
            }
            is VideoTrack.Internal -> {
                selectSubById(track.data.id)
                hasLoadedSubs.update { _ -> true }
                checkFileLoaded()
            }
        }
    }

    fun selectAudio(track: VideoTrack) {
        when (track) {
            is VideoTrack.External -> {
                if (track.id == null) {
                    updateAudioTrackAt(track.index) {
                        it.copy(state = TrackState.Loading)
                    }
                    loadExternalTrack("audio-add", track)
                } else {
                    selectAudioById(track.id)
                    hasLoadedAudio.update { _ -> true }
                    checkFileLoaded()
                }
            }
            is VideoTrack.Internal -> {
                selectAudioById(track.data.id)
                hasLoadedAudio.update { _ -> true }
                checkFileLoaded()
            }
        }
    }

    private fun onAudioTrackSelectChange() {
        val id = mpv.getPropertyInt("aid")

        _externalAudioTracks.update { audioTracks ->
            audioTracks.map {
                it.copy(mainSelection = if (it.id != null && it.id == id) 0 else -1)
            }
        }
    }

    fun onTrackLoadedFailure(url: String) {
        val subtitleIdx = externalSubtitleTracks.value.indexOfFirst {
            it.data.url == url
        }
        if (subtitleIdx != -1) {
            updateSubtitleTrackAt(subtitleIdx) {
                it.copy(state = TrackState.Error)
            }
            hasLoadedSubs.update { _ -> true }
            checkFileLoaded()
        }
        val audioIdx = externalAudioTracks.value.indexOfFirst {
            it.data.url == url
        }
        if (audioIdx != -1) {
            updateAudioTrackAt(audioIdx) {
                it.copy(state = TrackState.Error)
            }
            hasLoadedAudio.update { _ -> true }
            checkFileLoaded()
        }
    }

    fun onSubtitleTrackSelectChange() {
        val id = mpv.getPropertyInt("sid")
        val sid = mpv.getPropertyInt("secondary-sid")

        _externalSubtitleTracks.update { subtitleTracks ->
            subtitleTracks.map {
                it.copy(
                    mainSelection = when (it.id) {
                        null -> -1
                        id -> 0
                        sid -> 1
                        else -> -1
                    },
                )
            }
        }
    }

    private fun selectSubById(id: Int) {
        val selectedSubs = Pair(mpv.getPropertyInt("sid"), mpv.getPropertyInt("secondary-sid"))
        when (id) {
            selectedSubs.first -> Pair(selectedSubs.second, null)
            selectedSubs.second -> Pair(selectedSubs.first, null)
            else -> if (selectedSubs.first != null) Pair(selectedSubs.first, id) else Pair(id, null)
        }.let {
            it.second?.let { mpv.setPropertyInt("secondary-sid", it) }
                ?: mpv.setPropertyBoolean("secondary-sid", false)
            it.first?.let { mpv.setPropertyInt("sid", it) } ?: mpv.setPropertyBoolean("sid", false)
        }
    }

    private fun selectAudioById(id: Int) {
        if (id == mpv.getPropertyInt("aid")) {
            mpv.setPropertyBoolean("aid", false)
        } else {
            mpv.setPropertyInt("aid", id)
        }
    }

    private fun updateSubtitleTrackAt(index: Int, transform: (VideoTrack.External) -> VideoTrack.External) {
        _externalSubtitleTracks.update { externalSubtitles ->
            externalSubtitles.toMutableList().apply {
                if (index in indices) this[index] = transform(this[index])
            }
        }
    }

    private fun updateAudioTrackAt(index: Int, transform: (VideoTrack.External) -> VideoTrack.External) {
        _externalAudioTracks.update { externalAudio ->
            externalAudio.toMutableList().apply {
                if (index in indices) this[index] = transform(this[index])
            }
        }
    }

    fun getChapterCount(): Int {
        return mpv.getPropertyInt("chapter-list/count") ?: 0
    }

    fun addTimestamps(timestamps: List<TimeStamp>) {
        if (timestamps.isEmpty()) return
        val current = mpv.getPropertyNode("chapter-list").decodeList<ChapterNode>(json).map {
            IndexedSegment(name = it.chapterTitle, start = it.time, chapterType = it.chapterType)
        }
        val merged = ChapterUtils.mergeChapters(current, timestamps, mpv.getPropertyInt("duration"))

        val node = MPVNode.ArrayNode(
            merged.map { c ->
                MPVNode.MapNode(
                    value = mapOf(
                        "time" to MPVNode.DoubleNode(c.start.toDouble()),
                        "title" to MPVNode.StringNode(c.name),
                    ),
                )
            }.toTypedArray(),
        )
        mpv.setPropertyNode("chapter-list", node)
        // An opening can start at chapter 0 without changing the observed chapter index.
        onChapterChanged(mpv.getPropertyInt("chapter"))
    }

    private fun checkFileLoaded() {
        if (!visible || !fileReady || !hasLoadedSubs.value || !hasLoadedAudio.value) return
        if (!_isLoadingEpisode.compareAndSet(expect = true, update = false)) return
        trackTimeout?.cancel()
        if (!pausedAfterLoad) unpause()
    }

    fun pauseUnpause() {
        if (visible && fileReady && !isLoadingEpisode.value) mpv.command("cycle", "pause")
    }

    fun pause() = mpv.setPropertyBoolean("pause", true)

    fun unpause() {
        if (visible && fileReady && !isLoadingEpisode.value) mpv.setPropertyBoolean("pause", false)
    }

    private val showStatusBar = playerPreferences.showSystemStatusBar().get()
    fun showControls() {
        if (sheetShown.value != Sheets.None ||
            panelShown.value != Panels.None ||
            dialogShown.value != Dialogs.None
        ) {
            return
        }
        if (showStatusBar) {
            viewModelScope.launch {
                eventChannel.send(Event.SetStatusBar(true))
            }
        }
        _controlsShown.update { true }
    }

    fun hideControls() {
        viewModelScope.launch {
            eventChannel.send(Event.SetStatusBar(false))
        }
        _controlsShown.update { false }
    }

    fun hideSeekBar() {
        _seekBarShown.update { false }
    }

    fun showSeekBar() {
        if (sheetShown.value != Sheets.None) return
        _seekBarShown.update { true }
    }

    fun lockControls() {
        _areControlsLocked.update { true }
    }

    fun unlockControls() {
        _areControlsLocked.update { false }
    }

    fun dismissSheet() {
        _dismissSheet.update { _ -> true }
    }

    private fun resetDismissSheet() {
        _dismissSheet.update { _ -> false }
    }

    fun showSheet(sheet: Sheets) {
        sheetShown.update { sheet }
        if (sheet == Sheets.None) {
            resetDismissSheet()
            showControls()
        } else {
            hideControls()
            panelShown.update { Panels.None }
            dialogShown.update { Dialogs.None }
        }
    }

    fun showPanel(panel: Panels) {
        panelShown.update { panel }
        if (panel == Panels.None) {
            showControls()
        } else {
            hideControls()
            sheetShown.update { Sheets.None }
            dialogShown.update { Dialogs.None }
        }
    }

    fun showDialog(dialog: Dialogs) {
        dialogShown.update { dialog }
        if (dialog == Dialogs.None) {
            showControls()
        } else {
            hideControls()
            sheetShown.update { Sheets.None }
            panelShown.update { Panels.None }
        }
    }

    fun seekBy(offset: Int, precise: Boolean = false) {
        mpv.command("seek", offset.toString(), if (precise) "relative+exact" else "relative")
    }

    fun seekTo(position: Int, precise: Boolean = true) {
        if (position !in 0..(mpv.getPropertyInt("duration") ?: 0)) return
        mpv.command("seek", position.toString(), if (precise) "absolute" else "absolute+keyframes")
    }

    fun changeBrightnessTo(
        brightness: Float,
    ) {
        currentBrightness.update { _ -> brightness.coerceIn(-0.75f, 1f) }
        viewModelScope.launch {
            eventChannel.send(Event.SetBrightness(brightness.coerceIn(0f, 1f)))
        }
    }

    fun displayBrightnessSlider() {
        isBrightnessSliderShown.update { true }
    }

    val maxVolume = audioManager.getMaxVolume()
    fun changeVolumeBy(change: Int) {
        val mpvVolume = mpv.getPropertyInt("volume")
        if ((volumeBoostCap ?: 100) > 100 && currentVolume.value == maxVolume) {
            if (mpvVolume == 100 && change < 0) changeVolumeTo(currentVolume.value + change)
            val finalMPVVolume = (mpvVolume?.plus(change))?.coerceAtLeast(100)

                ?: (currentVolume.value + change)

            if (finalMPVVolume in 100..(volumeBoostCap ?: (100 + audioPreferences.volumeBoostCap().get()))) {
                changeMPVVolumeTo(finalMPVVolume)
                return
            }
        }
        changeVolumeTo(currentVolume.value + change)
    }

    fun changeVolumeTo(volume: Int) {
        val newVolume = volume.coerceIn(0..maxVolume)
        audioManager.setVolume(newVolume)
        currentVolume.update { newVolume }
    }

    fun changeMPVVolumeTo(volume: Int) {
        mpv.setPropertyInt("volume", volume)
    }

    fun displayVolumeSlider() {
        isVolumeSliderShown.update { true }
    }

    fun setAutoPlay(value: Boolean) {
        val textRes = if (value) {
            AYMR.strings.enable_auto_play
        } else {
            AYMR.strings.disable_auto_play
        }
        playerUpdate.update { PlayerUpdates.ShowTextResource(textRes) }
        playerPreferences.autoplayEnabled().set(value)
    }

    @Suppress("DEPRECATION")
    fun changeVideoAspect(aspect: VideoAspect) {
        viewModelScope.launch {
            eventChannel.send(Event.ChangeVideoAspect(aspect))
        }
    }

    fun setAspect(aspect: VideoAspect, pan: Double, ratio: Double, userInitiated: Boolean) {
        mpv.setPropertyDouble("panscan", pan)
        mpv.setPropertyDouble("video-aspect-override", ratio)
        if (userInitiated) {
            playerPreferences.aspectState().set(aspect)
            playerUpdate.update { PlayerUpdates.AspectRatio }
        }
    }

    fun cycleScreenRotations() {
        viewModelScope.launch {
            eventChannel.send(Event.CycleRotations)
        }
    }

    fun handleLuaInvocation(property: String, value: String) {
        val data = value
            .removePrefix("\"")
            .removeSuffix("\"")
            .ifEmpty { return }

        mpv.setPropertyString(property, "")
        when (property.substringAfterLast("/")) {
            "show_text" -> playerUpdate.update { PlayerUpdates.ShowText(data) }
            "toggle_ui" -> {
                when (data) {
                    "show" -> showControls()
                    "toggle" -> {
                        if (controlsShown.value) hideControls() else showControls()
                    }
                    "hide" -> {
                        sheetShown.update { Sheets.None }
                        panelShown.update { Panels.None }
                        dialogShown.update { Dialogs.None }
                        hideControls()
                    }
                }
            }
            "show_panel" -> {
                when (data) {
                    "subtitle_settings" -> showPanel(Panels.SubtitleSettings)
                    "subtitle_delay" -> showPanel(Panels.SubtitleDelay)
                    "audio_delay" -> showPanel(Panels.AudioDelay)
                    "video_filters" -> showPanel(Panels.VideoFilters)
                }
            }
            "set_button_title" -> {
                _primaryButtonTitle.update { _ -> data }
            }
            "reset_button_title" -> {
                _customButtons.value.firstOrNull { it.isFavorite }?.let {
                    setPrimaryCustomButtonTitle(it)
                }
            }
            "switch_episode" -> {
                when (data) {
                    "n" -> changeEpisode(false)
                    "p" -> changeEpisode(true)
                }
            }
            "launch_int_picker" -> {
                val parts = data.split("|")
                if (parts.size != 6) return
                val (title, nameFormat, start, stop, step, pickerProperty) = parts
                val defaultValue = mpv.getPropertyInt(pickerProperty) ?: return

                val min = start.toIntOrNull() ?: return
                val max = stop.toIntOrNull() ?: return
                val increment = step.toIntOrNull()?.takeIf { it > 0 } ?: return
                if (max < min || (max.toLong() - min) / increment > 1000L) return
                showDialog(
                    Dialogs.IntegerPicker(
                        defaultValue = defaultValue,
                        minValue = min,
                        maxValue = max,
                        step = increment,
                        nameFormat = nameFormat,
                        title = title,
                        onChange = { mpv.setPropertyInt(pickerProperty, it) },
                        onDismissRequest = { showDialog(Dialogs.None) },
                    ),
                )
            }
            "show_seek_text" -> {
                val (forward, text) = data.split("|", limit = 2).takeIf { it.size == 2 } ?: return
                showSeekText(forward == "true", text)
            }
            "pause" -> {
                when (data) {
                    "pause" -> pause()
                    "unpause" -> unpause()
                    "pauseunpause" -> pauseUnpause()
                }
            }
            "seek_to_with_text" -> {
                val (seekValue, text) = data.split("|", limit = 2).takeIf { it.size == 2 } ?: return
                seekToWithText(seekValue.toIntOrNull() ?: return, text)
            }
            "seek_by_with_text" -> {
                val (seekValue, text) = data.split("|", limit = 2).takeIf { it.size == 2 } ?: return
                seekByWithText(seekValue.toIntOrNull() ?: return, text)
            }
            "seek_by" -> seekByWithText(data.toIntOrNull() ?: return, null)
            "seek_to" -> seekToWithText(data.toIntOrNull() ?: return, null)
            "toggle_button" -> {
                fun showButton() {
                    if (_primaryButton.value == null) {
                        _primaryButton.update {
                            customButtons.value.firstOrNull { it.isFavorite }
                        }
                    }
                }

                when (data) {
                    "show" -> showButton()
                    "hide" -> _primaryButton.update { null }
                    "toggle" -> if (_primaryButton.value == null) showButton() else _primaryButton.update { null }
                }
            }
            "software_keyboard" -> {
                viewModelScope.launch {
                    when (data) {
                        "show" -> eventChannel.send(Event.SetKeyboard(true))
                        "hide" -> eventChannel.send(Event.SetKeyboard(false))
                        "toggle" -> eventChannel.send(Event.ToggleKeyboard)
                    }
                }
            }
        }
    }

    private operator fun <T> List<T>.component6(): T = get(5)

    private val doubleTapToSeekDuration = gesturePreferences.skipLengthPreference().get()
    private val preciseSeek = gesturePreferences.playerSmoothSeek().get()
    private val showSeekBar = gesturePreferences.showSeekBar().get()

    private fun showSeekText(isForward: Boolean, text: String) {
        _seekText.update { _ -> text }
        _isSeekingForwards.update { _ -> isForward }
        _doubleTapSeekAmount.update { _ -> if (isForward) 1 else -1 }
        if (showSeekBar) showSeekBar()
    }

    private fun seekToWithText(seekValue: Int, text: String?) {
        _isSeekingForwards.value = seekValue > 0
        _doubleTapSeekAmount.value = seekValue - (pos ?: return)
        _seekText.update { _ -> text }
        seekTo(seekValue, preciseSeek)
        if (showSeekBar) showSeekBar()
    }

    private fun seekByWithText(value: Int, text: String?) {
        _doubleTapSeekAmount.update {
            if ((value < 0 && it < 0) || (pos ?: return) + value > (duration ?: return)) 0 else it + value
        }
        _seekText.update { text }
        _isSeekingForwards.value = value > 0
        seekBy(value, preciseSeek)
        if (showSeekBar) showSeekBar()
    }

    fun updateSeekAmount(amount: Int) {
        _doubleTapSeekAmount.update { _ -> amount }
    }

    fun updateSeekText(value: String?) {
        _seekText.update { _ -> value }
    }

    fun leftSeek() {
        if ((pos ?: return) > 0) _doubleTapSeekAmount.value -= doubleTapToSeekDuration
        _isSeekingForwards.value = false
        seekBy(-doubleTapToSeekDuration, preciseSeek)
        if (showSeekBar) showSeekBar()
    }

    fun rightSeek() {
        if ((pos ?: return) < (duration ?: return)) {
            _doubleTapSeekAmount.value += doubleTapToSeekDuration
        }
        _isSeekingForwards.value = true
        seekBy(doubleTapToSeekDuration, preciseSeek)
        if (showSeekBar) showSeekBar()
    }

    fun handleLeftDoubleTap() {
        when (gesturePreferences.leftDoubleTapGesture().get()) {
            SingleActionGesture.Seek -> {
                leftSeek()
            }
            SingleActionGesture.PlayPause -> {
                pauseUnpause()
            }
            SingleActionGesture.Custom -> {
                mpv.command("keypress", CustomKeyCodes.DoubleTapLeft.keyCode)
            }
            SingleActionGesture.None -> {}
            SingleActionGesture.Switch -> changeEpisode(true)
        }
    }

    fun handleCenterDoubleTap() {
        when (gesturePreferences.centerDoubleTapGesture().get()) {
            SingleActionGesture.PlayPause -> {
                pauseUnpause()
            }
            SingleActionGesture.Custom -> {
                mpv.command("keypress", CustomKeyCodes.DoubleTapCenter.keyCode)
            }
            SingleActionGesture.Seek -> {}
            SingleActionGesture.None -> {}
            SingleActionGesture.Switch -> {}
        }
    }

    fun handleRightDoubleTap() {
        when (gesturePreferences.rightDoubleTapGesture().get()) {
            SingleActionGesture.Seek -> {
                rightSeek()
            }
            SingleActionGesture.PlayPause -> {
                pauseUnpause()
            }
            SingleActionGesture.Custom -> {
                mpv.command("keypress", CustomKeyCodes.DoubleTapRight.keyCode)
            }
            SingleActionGesture.None -> {}
            SingleActionGesture.Switch -> changeEpisode(false)
        }
    }
    class ExceptionWithStringResource(
        message: String,
        val stringResource: StringResource,
    ) : Exception(message)

    /**
     * Returns the skipIntroLength used by this anime or the default one.
     */
    internal fun getAnimeSkipIntroLength(): Int {
        val default = gesturePreferences.defaultIntroLength().get()
        val anime = anime ?: return default
        val skipIntroLength = anime.skipIntroLength
        val skipIntroDisable = anime.skipIntroDisable
        return when {
            skipIntroDisable -> 0
            skipIntroLength <= 0 -> default
            else -> anime.skipIntroLength
        }
    }

    /**
     * Updates the skipIntroLength for the open anime.
     */
    fun setAnimeSkipIntroLength(skipIntroLength: Long) {
        val anime = anime ?: return
        if (!anime.favorite) return
        // Skip unnecessary database operation
        if (skipIntroLength == getAnimeSkipIntroLength().toLong()) return
        if (skipIntroLength !in 0L..Anime.ANIME_INTRO_MASK) return
        val flags = if (skipIntroLength == 0L) {
            anime.viewerFlags or Anime.ANIME_INTRO_DISABLE_MASK
        } else {
            val mask = Anime.ANIME_INTRO_MASK or Anime.ANIME_INTRO_DISABLE_MASK
            (anime.viewerFlags and mask.inv()) or skipIntroLength
        }
        viewModelScope.launch {
            if (Injekt.get<MangaRepository>().update(AnimeUpdate(anime.id, viewerFlags = flags))) {
                _currentAnime.update { if (it?.id == anime.id) it.copy(viewerFlags = flags) else it }
            }
        }
    }

    private suspend fun aniSkipResponse(duration: Int): List<TimeStamp>? {
        val animeId = anime?.id ?: return null
        val number = currentEpisode.value?.episodeNumber?.toInt()?.takeIf { it > 0 } ?: return null
        val tracks = Injekt.get<GetTracks>().await(animeId)
        val api = AniSkipApi()
        val malId = tracks.firstOrNull { it.trackerId == 1L }?.remoteId
            ?: tracks.firstOrNull { it.trackerId == 2L }?.let { api.getMalIdFromAL(it.remoteId) }
            ?: return null
        return if (malId > 0) api.getResult(malId, number, duration.toLong()) else null
    }

    val introSkipEnabled = playerPreferences.enableSkipIntro().get()
    private val autoSkip = playerPreferences.autoSkipIntro().get()
    private val netflixStyle = playerPreferences.enableNetflixStyleIntroSkip().get()

    private val defaultWaitingTime = playerPreferences.waitingTimeIntroSkip().get()

    private fun clearSkipAction() {
        lastSkipChapter = null
        _skipIntroText.value = null
        netflixTimeout.value = null
    }

    private fun onChapterChanged(chapterIndex: Int?) {
        if (!fileReady || !introSkipEnabled) return
        val chapter = chapterIndex?.takeIf { it >= 0 }?.let { index ->
            mpv.getPropertyNode("chapter-list").decodeList<ChapterNode>(json).getOrNull(index)
        }
        if (chapter == lastSkipChapter) return
        clearSkipAction()
        lastSkipChapter = chapter
        if (chapter == null || chapter.chapterType == ChapterType.Other) return
        when {
            netflixStyle -> {
                val message = context.stringResource(
                    AYMR.strings.player_aniskip_dontskip_toast,
                    chapter.chapterTitle,
                    defaultWaitingTime,
                )
                eventChannel.trySend(Event.ShowToastString(message))
                _skipIntroText.value = context.stringResource(AYMR.strings.player_aniskip_dontskip)
                netflixTimeout.value = defaultWaitingTime
            }
            autoSkip -> skipIntro(chapter.chapterTitle)
            else -> updateSkipIntroButton(chapter.chapterType)
        }
    }

    private fun skipIntro(chapterName: String) {
        mpv.command("add", "chapter", "1")
        showSeekText(true, context.applicationContext.stringResource(AYMR.strings.player_intro_skipped, chapterName))
    }

    private fun updateSkipIntroButton(chapterType: ChapterType) {
        val skipButtonString = chapterType.getStringRes()

        _skipIntroText.update { _ ->
            skipButtonString?.let {
                context.applicationContext.stringResource(
                    AYMR.strings.player_skip_action,
                    context.applicationContext.stringResource(skipButtonString),
                )
            }
        }
    }

    fun onSkipIntro() {
        val chapterIndex = mpv.getPropertyInt("chapter") ?: return
        val chapterList = mpv.getPropertyNode("chapter-list").decodeList<ChapterNode>(json)
        val chapter = chapterList.getOrNull(chapterIndex) ?: return

        if ((netflixTimeout.value ?: 0) > 0 && netflixStyle) {
            netflixTimeout.update { _ -> null }
            updateSkipIntroButton(chapter.chapterType)
            return
        }

        netflixTimeout.update { _ -> null }
        skipIntro(chapter.chapterTitle)
    }

    fun setPrimaryCustomButtonTitle(button: CustomButton) {
        _primaryButtonTitle.update { _ -> button.name }
    }

    private var wasPausedForScreenshot = false
    private var screenshotJob: Job? = null

    fun showScreenshot() {
        if (!fileReady || isLoadingEpisode.value) return
        wasPausedForScreenshot = mpv.getPropertyBoolean("pause") == true
        pause()
        showSheet(Sheets.Screenshot)
    }

    fun closeScreenshot() {
        showSheet(Sheets.None)
        if (!wasPausedForScreenshot && visible) unpause()
    }

    fun captureScreenshot(showSubtitles: Boolean, share: Boolean = false, art: ArtType? = null) {
        if (!fileReady || screenshotJob?.isActive == true) return
        val anime = anime
        val episode = currentEpisode.value
        val seconds = Utils.prettyTime(pos ?: 0)
        val title = listOfNotNull(anime?.title, mediaTitle.value, seconds).filter { it.isNotBlank() }.joinToString(" - ")
        val folder = if (playerPreferences.folderPerAnime().get() && anime != null) {
            DiskUtil.buildValidFilename(anime.title)
        } else {
            ""
        }
        screenshotJob = viewModelScope.launch {
            val file = context.cacheDir.resolve("player-${System.nanoTime()}.png")
            try {
                // Capture exactly one paused frame before handing the file to the IO dispatcher.
                mpv.command("screenshot-to-file", file.absolutePath, if (showSubtitles) "subtitles" else "video")
                val event = withIOContext {
                    check(file.isFile && file.length() > 0) { "Screenshot unavailable" }
                    if (art != null && anime != null && episode != null) {
                        Event.SetCoverResult(file.setAnimeArt(context, anime, episode, art), art)
                    } else {
                        val uri = file.saveScreenshot(context, title, folder, share)
                        if (share) Event.ShareImage(uri, seconds) else Event.SavedImage(SaveImageResult.Success(uri))
                    }
                }
                eventChannel.send(event)
                if (sheetShown.value == Sheets.Screenshot && !share) closeScreenshot()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                eventChannel.send(Event.SavedImage(SaveImageResult.Error(error)))
            } finally {
                file.delete()
            }
        }
    }

    sealed class SaveImageResult {
        class Success(val uri: Uri) : SaveImageResult()
        class Error(val error: Throwable) : SaveImageResult()
    }

    sealed class Event {
        data class SetCoverResult(val result: SetAsCover, val artType: ArtType) : Event()
        data class SavedImage(val result: SaveImageResult) : Event()
        data class ShareImage(val uri: Uri, val seconds: String) : Event()
        data class ShowToast(val stringResource: StringResource) : Event()
        data class ShowToastString(val string: String) : Event()
        data class ChangeEpisode(val episodeId: Long, val autoPlay: Boolean) : Event()
        data class SetVideo(val video: Video, val positionMs: Long) : Event()
        data class SetStatusBar(val show: Boolean) : Event()
        data class SetBrightness(val brightness: Float) : Event()
        data class ChangeVideoAspect(val aspect: VideoAspect) : Event()
        data object CycleRotations : Event()
        data object ToggleKeyboard : Event()
        data class SetKeyboard(val show: Boolean) : Event()

        data class SetVideoLoadError(val error: Throwable) : Event()
    }
}

private val FONT_EXTENSION_REGEX = Regex($$""".*\.[ot]tf$""")

fun Float.normalize(inMin: Float, inMax: Float, outMin: Float, outMax: Float): Float {
    return (this - inMin) * (outMax - outMin) / (inMax - inMin) + outMin
}
