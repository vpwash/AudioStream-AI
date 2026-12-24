package com.audiostream.ai.media

import com.audiostream.ai.data.local.entity.MediaItemEntity
import com.audiostream.ai.data.work.StorageRetentionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageRetentionAndPlaybackTest {

    @Test
    fun `selectDownloadsToPrune keeps newest N and protects active playback`() {
        val downloaded = listOf(
            downloadedItem("ep1", publishedAt = 1_000L),
            downloadedItem("ep2", publishedAt = 2_000L),
            downloadedItem("ep3", publishedAt = 3_000L),
            downloadedItem("ep4", publishedAt = 4_000L)
        )

        val pruned = StorageRetentionPolicy.selectDownloadsToPrune(
            downloadedForSource = downloaded,
            maxKeptPerFeed = 2,
            activePlayingMediaId = "ep1"
        )
        assertEquals(listOf("ep2"), pruned.map { it.id })
    }

    @Test
    fun `selectDownloadsToPrune returns empty when unlimited`() {
        val downloaded = listOf(downloadedItem("ep1", 1_000L), downloadedItem("ep2", 2_000L))
        assertTrue(StorageRetentionPolicy.selectDownloadsToPrune(downloaded, maxKeptPerFeed = 0).isEmpty())
    }

    @Test
    fun `isConsideredPlayed detects 95 percent and last 30 seconds`() {
        // 1 hour episode: 95% = 3,420,000ms
        val oneHour = 3_600_000L
        assertFalse(PlaybackCompletionEvaluator.isConsideredPlayed(3_000_000L, oneHour))
        assertTrue(PlaybackCompletionEvaluator.isConsideredPlayed(3_420_000L, oneHour))
        // 2 minute episode: last 30s = 90,000ms
        assertFalse(PlaybackCompletionEvaluator.isConsideredPlayed(80_000L, 120_000L))
        assertTrue(PlaybackCompletionEvaluator.isConsideredPlayed(95_000L, 120_000L))
        // Custom outro skip (90s)
        assertTrue(PlaybackCompletionEvaluator.isConsideredPlayed(3_520_000L, oneHour, outroSkipSec = 90))
    }

    @Test
    fun `shouldTriggerOutroSkip respects configured outro duration`() {
        val tenMin = 600_000L
        assertFalse(PlaybackCompletionEvaluator.shouldTriggerOutroSkip(590_000L, tenMin, outroSkipSec = 0))
        assertFalse(PlaybackCompletionEvaluator.shouldTriggerOutroSkip(500_000L, tenMin, outroSkipSec = 60))
        assertTrue(PlaybackCompletionEvaluator.shouldTriggerOutroSkip(545_000L, tenMin, outroSkipSec = 60))
        assertFalse(PlaybackCompletionEvaluator.shouldTriggerOutroSkip(10_000L, 30_000L, outroSkipSec = 60))
    }

    private fun downloadedItem(id: String, publishedAt: Long) = MediaItemEntity(
        id = id,
        sourceId = "feed-1",
        type = MediaItemEntity.TYPE_PODCAST,
        title = id,
        author = "Host",
        artworkUrl = null,
        durationMs = 600_000L,
        publishedAt = publishedAt,
        remoteUrl = "https://example.com/$id.mp3",
        localFilePath = "/tmp/$id.mp3",
        downloadStatus = MediaItemEntity.DOWNLOAD_DOWNLOADED
    )
}
