package com.audiostream.ai.media

object PlaybackCompletionEvaluator {
    const val COMPLETION_RATIO_THRESHOLD = 0.95
    const val DEFAULT_END_THRESHOLD_MS = 30_000L

    fun isConsideredPlayed(
        positionMs: Long,
        durationMs: Long,
        outroSkipSec: Int = 0
    ): Boolean {
        if (durationMs <= 0L) return false
        val tailThresholdMs = maxOf(DEFAULT_END_THRESHOLD_MS, outroSkipSec.coerceAtLeast(0) * 1_000L)
        val byTail = positionMs >= (durationMs - tailThresholdMs).coerceAtLeast(0L)
        val byRatio = (positionMs.toDouble() / durationMs.toDouble()) >= COMPLETION_RATIO_THRESHOLD
        return byTail || byRatio
    }

    fun shouldTriggerOutroSkip(
        positionMs: Long,
        durationMs: Long,
        outroSkipSec: Int
    ): Boolean {
        if (outroSkipSec <= 0) return false
        val outroMs = outroSkipSec * 1_000L
        if (durationMs <= outroMs) return false
        return positionMs >= (durationMs - outroMs)
    }
}
