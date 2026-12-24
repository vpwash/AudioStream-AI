package com.audiostream.ai.ui.home

import com.audiostream.ai.data.local.QueueSortOrder
import com.audiostream.ai.data.local.entity.MediaItemEntity
import com.audiostream.ai.data.remote.YouTubeRepository
import org.junit.Assert.assertEquals
import org.junit.Test

class QueueOrganizerTest {

    private val items = listOf(
        item("old-unplayed", publishedAt = 1_000L, durationMs = 600_000L, isPlayed = false),
        item("new-played", publishedAt = 9_000L, durationMs = 1_200_000L, isPlayed = true),
        item("mid-short", publishedAt = 5_000L, durationMs = 180_000L, isPlayed = false),
        item("pinned", publishedAt = 2_000L, durationMs = 0L, isPlayed = false, queueOrder = -2L)
    )

    @Test
    fun `hides played items when hidePlayed is true`() {
        val result = QueueOrganizer.sortQueue(items, QueueSortOrder.NEWEST_FIRST, hidePlayed = true)
        assertEquals(listOf("pinned", "mid-short", "old-unplayed"), result.map { it.id })
    }

    @Test
    fun `sorts unplayed items before played items`() {
        val result = QueueOrganizer.sortQueue(items, QueueSortOrder.UNPLAYED_FIRST, hidePlayed = false)
        assertEquals(listOf("pinned", "mid-short", "old-unplayed", "new-played"), result.map { it.id })
    }

    @Test
    fun `sorts shortest first with unknown durations last`() {
        val result = QueueOrganizer.sortQueue(items, QueueSortOrder.SHORTEST_FIRST, hidePlayed = false)
        assertEquals(listOf("mid-short", "old-unplayed", "new-played", "pinned"), result.map { it.id })
    }

    @Test
    fun `respects custom queue order`() {
        val custom = listOf(
            item("b", publishedAt = 9_000L, durationMs = 100L, isPlayed = false, queueOrder = 2L),
            item("a", publishedAt = 1_000L, durationMs = 100L, isPlayed = false, queueOrder = 1L),
            item("c", publishedAt = 5_000L, durationMs = 100L, isPlayed = false, queueOrder = 3L)
        )
        val result = QueueOrganizer.sortQueue(custom, QueueSortOrder.CUSTOM, hidePlayed = false)
        assertEquals(listOf("a", "b", "c"), result.map { it.id })
    }

    @Test
    fun `limitLatestPerSource keeps only 5 latest items per podcast or channel`() {
        val feedItems = (1..8).map { idx ->
            item("pod-$idx", publishedAt = idx * 1_000L, durationMs = 100L, isPlayed = false)
        }
        val ytChannelItems = (1..7).map { idx ->
            item("yt-$idx", publishedAt = idx * 1_000L, durationMs = 100L, isPlayed = false)
                .copy(sourceId = "yt_ch_1", type = MediaItemEntity.TYPE_YOUTUBE)
        }

        val limited = QueueOrganizer.limitLatestPerSource(feedItems + ytChannelItems)
        val podIds = limited.filter { it.sourceId == "src" }.map { it.id }.toSet()
        val ytIds = limited.filter { it.sourceId == "yt_ch_1" }.map { it.id }.toSet()

        assertEquals(setOf("pod-4", "pod-5", "pod-6", "pod-7", "pod-8"), podIds)
        assertEquals(setOf("yt-3", "yt-4", "yt-5", "yt-6", "yt-7"), ytIds)
    }

    @Test
    fun `limitLatestPerSource leaves saved single YouTube videos uncapped`() {
        val singles = (1..7).map { idx ->
            item("single-$idx", publishedAt = idx * 1_000L, durationMs = 100L, isPlayed = false)
                .copy(sourceId = YouTubeRepository.SINGLE_VIDEOS_SOURCE_ID, type = MediaItemEntity.TYPE_YOUTUBE)
        }

        val limited = QueueOrganizer.limitLatestPerSource(singles)
        assertEquals(7, limited.size)
    }

    @Test
    fun `buildQueueView caps unified view to 5 but shows all items for a selected channel`() {
        val ch1 = (1..12).map { idx ->
            item("ch1-$idx", publishedAt = idx * 1_000L, durationMs = 100L, isPlayed = idx == 12)
                .copy(sourceId = "ch-1", type = MediaItemEntity.TYPE_YOUTUBE)
        }
        val ch2 = (1..8).map { idx ->
            item("ch2-$idx", publishedAt = idx * 1_000L, durationMs = 100L, isPlayed = false)
                .copy(sourceId = "ch-2", type = MediaItemEntity.TYPE_PODCAST)
        }
        val all = ch1 + ch2

        val unified = QueueOrganizer.buildQueueView(
            allItems = all,
            filter = QueueFilter.ALL,
            selectedSourceId = null,
            sortOrder = QueueSortOrder.NEWEST_FIRST,
            hidePlayed = false
        )
        assertEquals(10, unified.size) // 5 from ch-1 + 5 from ch-2

        val channelOnly = QueueOrganizer.buildQueueView(
            allItems = all,
            filter = QueueFilter.ALL,
            selectedSourceId = "ch-1",
            sortOrder = QueueSortOrder.NEWEST_FIRST,
            hidePlayed = false
        )
        assertEquals(12, channelOnly.size)
        assertEquals(true, channelOnly.all { it.sourceId == "ch-1" })

        val channelHidePlayed = QueueOrganizer.buildQueueView(
            allItems = all,
            filter = QueueFilter.ALL,
            selectedSourceId = "ch-1",
            sortOrder = QueueSortOrder.NEWEST_FIRST,
            hidePlayed = true
        )
        assertEquals(11, channelHidePlayed.size)
    }

    private fun item(
        id: String,
        publishedAt: Long,
        durationMs: Long,
        isPlayed: Boolean,
        queueOrder: Long = 0L
    ) = MediaItemEntity(
        id = id,
        sourceId = "src",
        type = MediaItemEntity.TYPE_PODCAST,
        title = id,
        author = "Author",
        artworkUrl = null,
        durationMs = durationMs,
        publishedAt = publishedAt,
        remoteUrl = "https://example.com/$id.mp3",
        isPlayed = isPlayed,
        queueOrder = queueOrder
    )
}
