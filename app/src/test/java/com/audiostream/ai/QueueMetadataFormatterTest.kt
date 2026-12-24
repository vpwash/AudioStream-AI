package com.audiostream.ai.ui.home

import com.audiostream.ai.data.local.entity.MediaItemEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QueueMetadataFormatterTest {

    private val now = 1_766_600_000_000L

    @Test
    fun `formatRelativeAvailability returns null for non-positive timestamp`() {
        assertNull(QueueMetadataFormatter.formatRelativeAvailability(0L, now))
        assertNull(QueueMetadataFormatter.formatRelativeAvailability(-5_000L, now))
    }

    @Test
    fun `formatRelativeAvailability handles future and sub-minute timestamps`() {
        assertEquals("Just now", QueueMetadataFormatter.formatRelativeAvailability(now + 10_000L, now))
        assertEquals("Just now", QueueMetadataFormatter.formatRelativeAvailability(now - 30_000L, now))
    }

    @Test
    fun `formatRelativeAvailability formats minutes hours and days explicitly`() {
        assertEquals(
            "1 min ago",
            QueueMetadataFormatter.formatRelativeAvailability(now - QueueMetadataFormatter.MINUTE_MS, now)
        )
        assertEquals(
            "45 mins ago",
            QueueMetadataFormatter.formatRelativeAvailability(now - 45 * QueueMetadataFormatter.MINUTE_MS, now)
        )
        assertEquals(
            "1 hour ago",
            QueueMetadataFormatter.formatRelativeAvailability(now - QueueMetadataFormatter.HOUR_MS, now)
        )
        assertEquals(
            "23 hours ago",
            QueueMetadataFormatter.formatRelativeAvailability(now - 23 * QueueMetadataFormatter.HOUR_MS, now)
        )
        assertEquals(
            "1 day ago",
            QueueMetadataFormatter.formatRelativeAvailability(now - QueueMetadataFormatter.DAY_MS, now)
        )
        assertEquals(
            "10 days ago",
            QueueMetadataFormatter.formatRelativeAvailability(now - 10 * QueueMetadataFormatter.DAY_MS, now)
        )
        assertEquals(
            "45 days ago",
            QueueMetadataFormatter.formatRelativeAvailability(now - 45 * QueueMetadataFormatter.DAY_MS, now)
        )
    }

    @Test
    fun `findNewestItemIdsBySource marks only the newest valid item per source`() {
        val items = listOf(
            fakeItem(id = "pod-old", sourceId = "src-pod", type = MediaItemEntity.TYPE_PODCAST, publishedAt = now - 3 * QueueMetadataFormatter.DAY_MS),
            fakeItem(id = "pod-new", sourceId = "src-pod", type = MediaItemEntity.TYPE_PODCAST, publishedAt = now - 2 * QueueMetadataFormatter.HOUR_MS),
            fakeItem(id = "yt-old", sourceId = "src-yt", type = MediaItemEntity.TYPE_YOUTUBE, publishedAt = now - 5 * QueueMetadataFormatter.DAY_MS),
            fakeItem(id = "yt-new", sourceId = "src-yt", type = MediaItemEntity.TYPE_YOUTUBE, publishedAt = now - 1 * QueueMetadataFormatter.DAY_MS),
            fakeItem(id = "unknown-date", sourceId = "src-unknown", type = MediaItemEntity.TYPE_PODCAST, publishedAt = 0L)
        )

        val newestIds = QueueMetadataFormatter.findNewestItemIdsBySource(items)
        assertEquals(setOf("pod-new", "yt-new"), newestIds)
    }

    private fun fakeItem(
        id: String,
        sourceId: String,
        type: String,
        publishedAt: Long
    ) = MediaItemEntity(
        id = id,
        sourceId = sourceId,
        type = type,
        title = "Title $id",
        author = "Author",
        artworkUrl = null,
        durationMs = 60_000L,
        publishedAt = publishedAt,
        remoteUrl = "https://example.com/$id"
    )
}
