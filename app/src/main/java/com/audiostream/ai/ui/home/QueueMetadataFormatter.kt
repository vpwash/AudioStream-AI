package com.audiostream.ai.ui.home

import com.audiostream.ai.data.local.entity.MediaItemEntity

object QueueMetadataFormatter {
    const val MINUTE_MS = 60_000L
    const val HOUR_MS = 3_600_000L
    const val DAY_MS = 86_400_000L

    fun formatRelativeAvailability(publishedAtMs: Long, nowMs: Long): String? {
        if (publishedAtMs <= 0L) return null
        val diffMs = (nowMs - publishedAtMs).coerceAtLeast(0L)
        return when {
            diffMs < MINUTE_MS -> "Just now"
            diffMs < HOUR_MS -> {
                val mins = diffMs / MINUTE_MS
                if (mins == 1L) "1 min ago" else "$mins mins ago"
            }
            diffMs < DAY_MS -> {
                val hours = diffMs / HOUR_MS
                if (hours == 1L) "1 hour ago" else "$hours hours ago"
            }
            else -> {
                val days = diffMs / DAY_MS
                if (days == 1L) "1 day ago" else "$days days ago"
            }
        }
    }

    fun findNewestItemIdsBySource(items: List<MediaItemEntity>): Set<String> {
        return items
            .asSequence()
            .filter { it.publishedAt > 0L }
            .groupBy { it.sourceId }
            .values
            .mapNotNull { sourceItems ->
                sourceItems.maxByOrNull { it.publishedAt }?.id
            }
            .toSet()
    }
}
