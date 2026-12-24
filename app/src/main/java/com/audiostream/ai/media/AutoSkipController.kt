package com.audiostream.ai.media

import androidx.media3.common.Player
import com.audiostream.ai.data.AudioStreamRepository
import com.audiostream.ai.data.local.AppPreferences
import com.audiostream.ai.data.local.entity.SkipSegmentEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

object AutoSkipEvaluator {
    const val END_MARGIN_MS = 1_000L
    const val MANUAL_SCRUB_GRACE_MS = 5_000L

    fun findSegmentToSkip(
        positionMs: Long,
        segments: List<SkipSegmentEntity>,
        nowMs: Long,
        lastManualScrubTimeMs: Long,
        isTemporarilyDisabled: Boolean
    ): SkipSegmentEntity? {
        if (isTemporarilyDisabled) return null
        if ((nowMs - lastManualScrubTimeMs) <= MANUAL_SCRUB_GRACE_MS) return null

        return segments.firstOrNull { segment ->
            segment.isEnabled &&
                positionMs >= segment.startMs &&
                positionMs < (segment.endMs - END_MARGIN_MS)
        }
    }
}

class AutoSkipController(
    private val player: Player,
    private val repository: AudioStreamRepository,
    private val preferences: AppPreferences,
    private val eventBus: PlaybackEventBus,
    private val scope: CoroutineScope
) {
    private var pollJob: Job? = null
    private var segmentObserverJob: Job? = null
    private var currentMediaId: String? = null
    private var cachedSegments: List<SkipSegmentEntity> = emptyList()
    private var currentOutroSkipSec: Int = 0
    private var currentFallbackDurationMs: Long = 0L
    private var markedPlayedMediaId: String? = null
    private var outroSkippedMediaId: String? = null
    private var ticksSinceLastSave = 0

    fun onMediaItemChanged(mediaId: String?) {
        if (mediaId == currentMediaId) return
        currentMediaId = mediaId
        cachedSegments = emptyList()
        currentOutroSkipSec = 0
        currentFallbackDurationMs = 0L
        outroSkippedMediaId = null
        markedPlayedMediaId = null
        segmentObserverJob?.cancel()

        if (mediaId != null) {
            segmentObserverJob = scope.launch {
                val item = repository.getMediaItem(mediaId)
                if (item != null) {
                    currentFallbackDurationMs = item.durationMs
                    val source = repository.getFeedSource(item.sourceId)
                    currentOutroSkipSec = source?.outroSkipSec ?: 0
                }
                repository.observeSkipSegments(mediaId).collect { segments ->
                    cachedSegments = segments
                }
            }
        }
    }

    fun start() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive) {
                if (player.isPlaying) {
                    val mediaId = currentMediaId ?: player.currentMediaItem?.mediaId
                    if (mediaId != null) {
                        val positionMs = player.currentPosition
                        val disabled = !preferences.autoSkipGlobalEnabled.value ||
                            eventBus.isTrackAutoSkipDisabled(mediaId)

                        val nowMs = System.currentTimeMillis()
                        val effectiveDurationMs = player.duration.takeIf { it > 0L } ?: currentFallbackDurationMs

                        val target = AutoSkipEvaluator.findSegmentToSkip(
                            positionMs = positionMs,
                            segments = cachedSegments,
                            nowMs = nowMs,
                            lastManualScrubTimeMs = eventBus.lastManualScrubTime,
                            isTemporarilyDisabled = disabled
                        )

                        if (target != null) {
                            player.seekTo(target.endMs)
                            eventBus.emitSkipEvent(
                                SkipEvent(
                                    mediaItemId = mediaId,
                                    label = target.label,
                                    source = target.source,
                                    skippedFromMs = positionMs,
                                    skippedToMs = target.endMs
                                )
                            )
                        } else if (
                            !disabled &&
                            outroSkippedMediaId != mediaId &&
                            (nowMs - eventBus.lastManualScrubTime) > AutoSkipEvaluator.MANUAL_SCRUB_GRACE_MS &&
                            PlaybackCompletionEvaluator.shouldTriggerOutroSkip(
                                positionMs = positionMs,
                                durationMs = effectiveDurationMs,
                                outroSkipSec = currentOutroSkipSec
                            )
                        ) {
                            outroSkippedMediaId = mediaId
                            markedPlayedMediaId = mediaId
                            launch { repository.markPlayed(mediaId, true, activePlayingMediaId = mediaId) }
                            eventBus.emitSkipEvent(
                                SkipEvent(
                                    mediaItemId = mediaId,
                                    label = "outro",
                                    source = "SHOW_OUTRO",
                                    skippedFromMs = positionMs,
                                    skippedToMs = effectiveDurationMs
                                )
                            )
                            if (player.hasNextMediaItem()) {
                                player.seekToNextMediaItem()
                            } else {
                                player.pause()
                            }
                        }

                        // Persist playback position every ~5 seconds (20 * 250ms)
                        ticksSinceLastSave++
                        if (ticksSinceLastSave >= 20) {
                            ticksSinceLastSave = 0
                            launch {
                                repository.savePlaybackPosition(mediaId, positionMs)
                                if (
                                    markedPlayedMediaId != mediaId &&
                                    PlaybackCompletionEvaluator.isConsideredPlayed(
                                        positionMs = positionMs,
                                        durationMs = effectiveDurationMs,
                                        outroSkipSec = currentOutroSkipSec
                                    )
                                ) {
                                    markedPlayedMediaId = mediaId
                                    repository.markPlayed(mediaId, true, activePlayingMediaId = mediaId)
                                }
                            }
                        }
                    }
                }
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    fun stop() {
        pollJob?.cancel()
        pollJob = null
        segmentObserverJob?.cancel()
        segmentObserverJob = null
    }

    companion object {
        const val POLL_INTERVAL_MS = 250L
    }
}
