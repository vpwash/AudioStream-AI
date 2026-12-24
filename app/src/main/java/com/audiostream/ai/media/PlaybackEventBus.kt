package com.audiostream.ai.media

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class SkipEvent(
    val mediaItemId: String,
    val label: String,
    val source: String,
    val skippedFromMs: Long,
    val skippedToMs: Long
)

class PlaybackEventBus {
    private val _skipEvents = MutableSharedFlow<SkipEvent>(extraBufferCapacity = 16)
    val skipEvents: SharedFlow<SkipEvent> = _skipEvents.asSharedFlow()

    @Volatile
    var lastManualScrubTime: Long = 0L

    private val _disabledAutoSkipTrackIds = MutableStateFlow<Set<String>>(emptySet())
    val disabledAutoSkipTrackIds: StateFlow<Set<String>> = _disabledAutoSkipTrackIds.asStateFlow()

    fun recordManualScrub(nowMs: Long = System.currentTimeMillis()) {
        lastManualScrubTime = nowMs
    }

    fun emitSkipEvent(event: SkipEvent) {
        _skipEvents.tryEmit(event)
    }

    fun setTrackAutoSkipDisabled(mediaItemId: String, disabled: Boolean) {
        _disabledAutoSkipTrackIds.update { current ->
            if (disabled) current + mediaItemId else current - mediaItemId
        }
    }

    fun isTrackAutoSkipDisabled(mediaItemId: String): Boolean {
        return mediaItemId in _disabledAutoSkipTrackIds.value
    }
}
