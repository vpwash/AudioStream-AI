package com.audiostream.ai.ui.player

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.audiostream.ai.ai.EpisodeAiInsights
import com.audiostream.ai.data.AudioStreamRepository
import com.audiostream.ai.data.local.AppPreferences
import com.audiostream.ai.data.local.entity.MediaItemEntity
import com.audiostream.ai.data.local.entity.SkipSegmentEntity
import com.audiostream.ai.media.AudioPlaybackService
import com.audiostream.ai.media.MediaTreeProvider.Companion.toMedia3Item
import com.audiostream.ai.media.PlaybackEventBus
import com.audiostream.ai.media.SkipEvent
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PlayerUiState(
    val currentItem: MediaItemEntity? = null,
    val currentMediaId: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val sleepTimerRemainingSec: Int = 0,
    val skipSegments: List<SkipSegmentEntity> = emptyList(),
    val isAutoSkipDisabledForTrack: Boolean = false,
    val isBuffering: Boolean = false,
    val seekBackSec: Int = 15,
    val seekForwardSec: Int = 30,
    val skipSilenceEnabled: Boolean = false,
    val voiceBoostEnabled: Boolean = false,
    val isVideoMode: Boolean = false,
    val aiInsights: EpisodeAiInsights? = null
)

class PlayerViewModel(
    context: Context,
    private val repository: AudioStreamRepository,
    private val preferences: AppPreferences,
    private val eventBus: PlaybackEventBus
) : ViewModel() {

    private val appContext = context.applicationContext
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var positionJob: Job? = null
    private var segmentJob: Job? = null
    private var itemJob: Job? = null
    private var sourceJob: Job? = null
    private var sleepTimerJob: Job? = null

    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    val playerFlow: StateFlow<Player?> = AudioPlaybackService.activePlayer

    private val _skipToasts = MutableSharedFlow<SkipEvent>(extraBufferCapacity = 8)
    val skipToasts: SharedFlow<SkipEvent> = _skipToasts.asSharedFlow()

    init {
        connectToService()
        observeSkipEvents()
        observeDisabledTracks()
        observePlaybackPreferences()
    }

    private fun observePlaybackPreferences() {
        viewModelScope.launch {
            preferences.seekBackSec.collect { sec ->
                _uiState.update { it.copy(seekBackSec = sec) }
            }
        }
        viewModelScope.launch {
            preferences.seekForwardSec.collect { sec ->
                _uiState.update { it.copy(seekForwardSec = sec) }
            }
        }
        viewModelScope.launch {
            preferences.skipSilenceEnabled.collect { enabled ->
                _uiState.update { it.copy(skipSilenceEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            preferences.voiceBoostEnabled.collect { enabled ->
                _uiState.update { it.copy(voiceBoostEnabled = enabled) }
            }
        }
    }

    private fun connectToService() {
        val token = SessionToken(appContext, ComponentName(appContext, AudioPlaybackService::class.java))
        val future = MediaController.Builder(appContext, token).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                runCatching {
                    val mc = future.get()
                    controller = mc
                    mc.addListener(playerListener)
                    syncFromController(mc)
                    startPositionTicker()
                }
            },
            ContextCompat.getMainExecutor(appContext)
        )
    }

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            controller?.let { syncFromController(it) }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _uiState.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            _uiState.update {
                it.copy(
                    isBuffering = playbackState == Player.STATE_BUFFERING,
                    durationMs = controller?.duration?.coerceAtLeast(0L) ?: it.durationMs
                )
            }
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            _uiState.update { it.copy(playbackSpeed = playbackParameters.speed) }
        }
    }

    private fun syncFromController(mc: MediaController) {
        val mediaId = mc.currentMediaItem?.mediaId
        val duration = mc.duration.takeIf { it > 0L } ?: _uiState.value.durationMs
        _uiState.update {
            it.copy(
                currentMediaId = mediaId,
                isPlaying = mc.isPlaying,
                positionMs = mc.currentPosition.coerceAtLeast(0L),
                durationMs = duration,
                playbackSpeed = mc.playbackParameters.speed,
                isAutoSkipDisabledForTrack = mediaId != null && eventBus.isTrackAutoSkipDisabled(mediaId)
            )
        }
        if (mediaId != null) {
            loadTrackDetails(mediaId)
        }
    }

    private fun loadTrackDetails(mediaId: String) {
        segmentJob?.cancel()
        itemJob?.cancel()
        sourceJob?.cancel()
        itemJob = viewModelScope.launch {
            var observedSourceId: String? = null
            repository.observeMediaItem(mediaId).collect { entity ->
                if (entity != null) {
                    val isYouTube = entity.type == MediaItemEntity.TYPE_YOUTUBE
                    _uiState.update {
                        it.copy(
                            currentItem = entity,
                            durationMs = if (it.durationMs > 0L) it.durationMs else entity.durationMs,
                            isVideoMode = if (isYouTube) it.isVideoMode else false,
                            aiInsights = EpisodeAiInsights.fromJson(entity.aiSummaryJson)
                        )
                    }
                    if (isYouTube && observedSourceId != entity.sourceId) {
                        observedSourceId = entity.sourceId
                        sourceJob?.cancel()
                        sourceJob = viewModelScope.launch {
                            repository.observeFeedSource(entity.sourceId).collect { source ->
                                if (source != null) {
                                    _uiState.update { it.copy(isVideoMode = source.preferVideo) }
                                }
                            }
                        }
                    }
                }
            }
        }
        segmentJob = viewModelScope.launch {
            repository.observeSkipSegments(mediaId).collect { segments ->
                _uiState.update { it.copy(skipSegments = segments) }
            }
        }
    }

    private fun observeSkipEvents() {
        viewModelScope.launch {
            eventBus.skipEvents.collect { event ->
                _skipToasts.tryEmit(event)
            }
        }
    }

    private fun observeDisabledTracks() {
        viewModelScope.launch {
            eventBus.disabledAutoSkipTrackIds.collect { disabledIds ->
                val currentId = _uiState.value.currentMediaId
                _uiState.update {
                    it.copy(isAutoSkipDisabledForTrack = currentId != null && currentId in disabledIds)
                }
            }
        }
    }

    private fun startPositionTicker() {
        positionJob?.cancel()
        positionJob = viewModelScope.launch {
            while (isActive) {
                val mc = controller
                if (mc != null) {
                    val dur = mc.duration.takeIf { it > 0L } ?: _uiState.value.durationMs
                    _uiState.update {
                        it.copy(
                            positionMs = mc.currentPosition.coerceAtLeast(0L),
                            durationMs = dur
                        )
                    }
                }
                delay(250L)
            }
        }
    }

    fun playItem(item: MediaItemEntity, queue: List<MediaItemEntity> = listOf(item)) {
        val mc = controller ?: return
        val startIndex = queue.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
        val mediaItems = queue.map { it.toMedia3Item() }

        _uiState.update {
            it.copy(
                currentItem = item,
                currentMediaId = item.id,
                durationMs = item.durationMs,
                positionMs = item.lastPositionMs,
                isBuffering = true,
                aiInsights = EpisodeAiInsights.fromJson(item.aiSummaryJson)
            )
        }
        loadTrackDetails(item.id)

        mc.setMediaItems(mediaItems, startIndex, item.lastPositionMs.coerceAtLeast(0L))
        mc.prepare()
        mc.play()
    }

    fun enqueuePlayNext(item: MediaItemEntity) {
        val mc = controller ?: return
        if (mc.mediaItemCount == 0) {
            playItem(item)
            return
        }
        val insertIndex = (mc.currentMediaItemIndex + 1).coerceAtMost(mc.mediaItemCount)
        mc.addMediaItem(insertIndex, item.toMedia3Item())
    }

    fun togglePlayPause() {
        val mc = controller ?: return
        if (mc.isPlaying) mc.pause() else mc.play()
    }

    fun stopPlayback() {
        val mc = controller ?: return
        val mediaId = _uiState.value.currentMediaId
        val pos = mc.currentPosition.coerceAtLeast(0L)
        mc.pause()
        if (mediaId != null) {
            viewModelScope.launch {
                repository.savePlaybackPosition(mediaId, pos)
            }
        }
    }

    fun seekTo(positionMs: Long) {
        eventBus.recordManualScrub()
        val mc = controller ?: return
        val clamped = positionMs.coerceIn(0L, _uiState.value.durationMs.coerceAtLeast(0L))
        mc.seekTo(clamped)
        _uiState.update { it.copy(positionMs = clamped) }
    }

    fun replay15() {
        seekTo(_uiState.value.positionMs - preferences.seekBackSec.value * 1_000L)
    }

    fun forward30() {
        seekTo(_uiState.value.positionMs + preferences.seekForwardSec.value * 1_000L)
    }

    fun toggleSkipSilence() {
        preferences.setSkipSilenceEnabled(!preferences.skipSilenceEnabled.value)
    }

    fun toggleVoiceBoost() {
        preferences.setVoiceBoostEnabled(!preferences.voiceBoostEnabled.value)
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.75f, 2.5f)
        controller?.setPlaybackSpeed(clamped)
        _uiState.update { it.copy(playbackSpeed = clamped) }
    }

    fun setSleepTimerMinutes(minutes: Int) {
        sleepTimerJob?.cancel()
        if (minutes <= 0) {
            _uiState.update { it.copy(sleepTimerRemainingSec = 0) }
            return
        }
        var remaining = minutes * 60
        _uiState.update { it.copy(sleepTimerRemainingSec = remaining) }
        sleepTimerJob = viewModelScope.launch {
            while (remaining > 0 && isActive) {
                delay(1_000L)
                remaining--
                _uiState.update { it.copy(sleepTimerRemainingSec = remaining) }
            }
            if (remaining == 0) {
                controller?.pause()
            }
        }
    }

    fun toggleAutoSkipForCurrentTrack() {
        val mediaId = _uiState.value.currentMediaId ?: return
        val currentlyDisabled = eventBus.isTrackAutoSkipDisabled(mediaId)
        eventBus.setTrackAutoSkipDisabled(mediaId, !currentlyDisabled)
    }

    /**
     * Switches the active YouTube item between Video and Audio-Only modes while
     * preserving the exact playback position and persisting the channel preference.
     */
    fun setYouTubeVideoMode(preferVideo: Boolean) {
        val item = _uiState.value.currentItem ?: return
        if (item.type != MediaItemEntity.TYPE_YOUTUBE) return
        val mc = controller ?: return

        val resumePositionMs = mc.currentPosition.coerceAtLeast(0L)
        val wasPlaying = mc.isPlaying
        val currentIndex = mc.currentMediaItemIndex

        _uiState.update { it.copy(isVideoMode = preferVideo, isBuffering = true) }

        viewModelScope.launch {
            repository.savePlaybackPosition(item.id, resumePositionMs)
            repository.setChannelPreferVideo(item.sourceId, preferVideo)

            val updatedUri = repository.buildPlaybackUri(item, preferVideo = preferVideo)
            val updatedMediaItem = item.toMedia3Item(updatedUri)

            if (currentIndex >= 0 && currentIndex < mc.mediaItemCount) {
                mc.replaceMediaItem(currentIndex, updatedMediaItem)
                mc.seekTo(currentIndex, resumePositionMs)
            } else {
                mc.setMediaItem(updatedMediaItem, resumePositionMs)
            }
            mc.prepare()
            if (wasPlaying) {
                mc.play()
            }
        }
    }

    fun onChannelVideoPreferenceChanged(sourceId: String, preferVideo: Boolean) {
        val current = _uiState.value.currentItem
        if (current != null &&
            current.type == MediaItemEntity.TYPE_YOUTUBE &&
            current.sourceId == sourceId &&
            _uiState.value.isVideoMode != preferVideo
        ) {
            setYouTubeVideoMode(preferVideo)
        }
    }

    override fun onCleared() {
        positionJob?.cancel()
        segmentJob?.cancel()
        itemJob?.cancel()
        sourceJob?.cancel()
        sleepTimerJob?.cancel()
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        super.onCleared()
    }
}
