package com.audiostream.ai.data.work

import com.audiostream.ai.data.local.DownloadDeletePolicy
import com.audiostream.ai.data.local.entity.FeedSourceEntity
import com.audiostream.ai.data.local.entity.MediaItemEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoDownloadPolicyTest {

    private val hourMs = 3_600_000L
    private val dayMs = 86_400_000L
    private val now = 100L * dayMs

    @Test
    fun `selects only the newest episode per podcast source`() {
        val items = listOf(
            fakeItem("p1-old", "feed-1", MediaItemEntity.TYPE_PODCAST, publishedAt = 1_000L),
            fakeItem("p1-new", "feed-1", MediaItemEntity.TYPE_PODCAST, publishedAt = 5_000L),
            fakeItem("p2-old", "feed-2", MediaItemEntity.TYPE_PODCAST, publishedAt = 2_000L),
            fakeItem("p2-new", "feed-2", MediaItemEntity.TYPE_PODCAST, publishedAt = 9_000L)
        )

        val selected = AutoDownloadPolicy.selectNewestPodcastsToDownload(items).map { it.id }.toSet()
        assertEquals(setOf("p1-new", "p2-new"), selected)
    }

    @Test
    fun `ignores YouTube items and items without valid publish date`() {
        val items = listOf(
            fakeItem("yt-1", "yt-feed", MediaItemEntity.TYPE_YOUTUBE, publishedAt = 10_000L),
            fakeItem("no-date", "pod-feed", MediaItemEntity.TYPE_PODCAST, publishedAt = 0L),
            fakeItem("neg-date", "pod-feed-2", MediaItemEntity.TYPE_PODCAST, publishedAt = -1L)
        )

        assertTrue(AutoDownloadPolicy.selectNewestPodcastsToDownload(items).isEmpty())
    }

    @Test
    fun `skips already downloaded or downloading episodes and includes failed ones`() {
        val items = listOf(
            fakeItem("done", "feed-done", MediaItemEntity.TYPE_PODCAST, 5_000L, MediaItemEntity.DOWNLOAD_DOWNLOADED),
            fakeItem("busy", "feed-busy", MediaItemEntity.TYPE_PODCAST, 5_000L, MediaItemEntity.DOWNLOAD_DOWNLOADING),
            fakeItem("failed", "feed-failed", MediaItemEntity.TYPE_PODCAST, 5_000L, MediaItemEntity.DOWNLOAD_FAILED),
            fakeItem("none", "feed-none", MediaItemEntity.TYPE_PODCAST, 5_000L, MediaItemEntity.DOWNLOAD_NONE)
        )

        val selected = AutoDownloadPolicy.selectNewestPodcastsToDownload(items).map { it.id }.toSet()
        assertEquals(setOf("failed", "none"), selected)
    }

    @Test
    fun `selectEpisodesToDownloadForSource supports per-channel YouTube download count`() {
        val ytSource = fakeSource(
            id = "yt-1",
            type = FeedSourceEntity.TYPE_YOUTUBE_CHANNEL,
            autoDownloadEnabled = true,
            autoDownloadCount = 3
        )
        val items = listOf(
            fakeItem("v1", "yt-1", MediaItemEntity.TYPE_YOUTUBE, 1_000L),
            fakeItem("v2", "yt-1", MediaItemEntity.TYPE_YOUTUBE, 2_000L),
            fakeItem("v3", "yt-1", MediaItemEntity.TYPE_YOUTUBE, 3_000L, MediaItemEntity.DOWNLOAD_DOWNLOADED),
            fakeItem("v4", "yt-1", MediaItemEntity.TYPE_YOUTUBE, 4_000L, isPlayed = true),
            fakeItem("v5", "yt-1", MediaItemEntity.TYPE_YOUTUBE, 5_000L)
        )

        val selected = AutoDownloadPolicy.selectEpisodesToDownloadForSource(
            source = ytSource,
            items = items,
            globalAutoDownloadPodcasts = false,
            globalDefaultCount = 1
        )
        // Top 3 by date are v5, v4 (played -> skip), v3 (downloaded -> skip) => only v5
        assertEquals(listOf("v5"), selected.map { it.id })
    }

    @Test
    fun `selectEpisodesToDownloadForSource respects disabled channel and global podcast fallback`() {
        val disabledYt = fakeSource("yt-off", FeedSourceEntity.TYPE_YOUTUBE_CHANNEL, autoDownloadEnabled = false, autoDownloadCount = 5)
        val rssSource = fakeSource("rss-1", FeedSourceEntity.TYPE_PODCAST_RSS, autoDownloadEnabled = false, autoDownloadCount = 1)
        val items = listOf(
            fakeItem("y1", "yt-off", MediaItemEntity.TYPE_YOUTUBE, 5_000L),
            fakeItem("r1", "rss-1", MediaItemEntity.TYPE_PODCAST, 1_000L),
            fakeItem("r2", "rss-1", MediaItemEntity.TYPE_PODCAST, 2_000L),
            fakeItem("r3", "rss-1", MediaItemEntity.TYPE_PODCAST, 3_000L)
        )

        assertTrue(
            AutoDownloadPolicy.selectEpisodesToDownloadForSource(
                disabledYt, items, globalAutoDownloadPodcasts = true, globalDefaultCount = 2
            ).isEmpty()
        )
        val rssSelected = AutoDownloadPolicy.selectEpisodesToDownloadForSource(
            rssSource, items, globalAutoDownloadPodcasts = true, globalDefaultCount = 2
        )
        assertEquals(listOf("r3", "r2"), rssSelected.map { it.id })
    }

    @Test
    fun `selectDownloadsToDeleteForSource enforces age played limit and active playback protection`() {
        val sourcePlayed = fakeSource("s1", FeedSourceEntity.TYPE_PODCAST_RSS, deletePolicy = DownloadDeletePolicy.AFTER_PLAYED)
        val itemsPlayed = listOf(
            fakeItem("p-done", "s1", MediaItemEntity.TYPE_PODCAST, 1_000L, MediaItemEntity.DOWNLOAD_DOWNLOADED, isPlayed = true, downloadedAt = now),
            fakeItem("p-active", "s1", MediaItemEntity.TYPE_PODCAST, 2_000L, MediaItemEntity.DOWNLOAD_DOWNLOADED, isPlayed = true, downloadedAt = now),
            fakeItem("p-unplayed", "s1", MediaItemEntity.TYPE_PODCAST, 3_000L, MediaItemEntity.DOWNLOAD_DOWNLOADED, isPlayed = false, downloadedAt = now)
        )
        val deletedPlayed = StorageRetentionPolicy.selectDownloadsToDeleteForSource(
            sourcePlayed, itemsPlayed, DownloadDeletePolicy.NEVER, globalMaxKeptPerFeed = 0, nowMs = now, activePlayingMediaId = "p-active"
        )
        assertEquals(listOf("p-done"), deletedPlayed.map { it.id })

        val source24h = fakeSource("s2", FeedSourceEntity.TYPE_PODCAST_RSS, deletePolicy = DownloadDeletePolicy.AFTER_24_HOURS)
        val items24h = listOf(
            fakeItem("old-25h", "s2", MediaItemEntity.TYPE_PODCAST, 1_000L, MediaItemEntity.DOWNLOAD_DOWNLOADED, downloadedAt = now - 25L * hourMs),
            fakeItem("new-10h", "s2", MediaItemEntity.TYPE_PODCAST, 2_000L, MediaItemEntity.DOWNLOAD_DOWNLOADED, downloadedAt = now - 10L * hourMs)
        )
        assertEquals(
            listOf("old-25h"),
            StorageRetentionPolicy.selectDownloadsToDeleteForSource(source24h, items24h, DownloadDeletePolicy.NEVER, 0, now).map { it.id }
        )

        val source7d = fakeSource("s3", FeedSourceEntity.TYPE_YOUTUBE_CHANNEL, deletePolicy = DownloadDeletePolicy.AFTER_7_DAYS)
        val items7d = listOf(
            fakeItem("old-8d", "s3", MediaItemEntity.TYPE_YOUTUBE, 1_000L, MediaItemEntity.DOWNLOAD_DOWNLOADED, downloadedAt = now - 8L * dayMs),
            fakeItem("new-5d", "s3", MediaItemEntity.TYPE_YOUTUBE, 2_000L, MediaItemEntity.DOWNLOAD_DOWNLOADED, downloadedAt = now - 5L * dayMs)
        )
        assertEquals(
            listOf("old-8d"),
            StorageRetentionPolicy.selectDownloadsToDeleteForSource(source7d, items7d, DownloadDeletePolicy.NEVER, 0, now).map { it.id }
        )

        val source30d = fakeSource("s4", FeedSourceEntity.TYPE_PODCAST_RSS, deletePolicy = DownloadDeletePolicy.AFTER_30_DAYS)
        val items30d = listOf(
            fakeItem("old-31d", "s4", MediaItemEntity.TYPE_PODCAST, 1_000L, MediaItemEntity.DOWNLOAD_DOWNLOADED, downloadedAt = now - 31L * dayMs),
            fakeItem("new-12d", "s4", MediaItemEntity.TYPE_PODCAST, 2_000L, MediaItemEntity.DOWNLOAD_DOWNLOADED, downloadedAt = now - 12L * dayMs)
        )
        assertEquals(
            listOf("old-31d"),
            StorageRetentionPolicy.selectDownloadsToDeleteForSource(source30d, items30d, DownloadDeletePolicy.NEVER, 0, now).map { it.id }
        )

        val sourceLimit = fakeSource("s5", FeedSourceEntity.TYPE_PODCAST_RSS, autoDownloadCount = 2, deletePolicy = DownloadDeletePolicy.KEEP_LIMIT_ONLY)
        val itemsLimit = listOf(
            fakeItem("l1", "s5", MediaItemEntity.TYPE_PODCAST, 1_000L, MediaItemEntity.DOWNLOAD_DOWNLOADED, downloadedAt = now),
            fakeItem("l2", "s5", MediaItemEntity.TYPE_PODCAST, 2_000L, MediaItemEntity.DOWNLOAD_DOWNLOADED, downloadedAt = now),
            fakeItem("l3", "s5", MediaItemEntity.TYPE_PODCAST, 3_000L, MediaItemEntity.DOWNLOAD_DOWNLOADED, downloadedAt = now)
        )
        assertEquals(
            listOf("l1"),
            StorageRetentionPolicy.selectDownloadsToDeleteForSource(sourceLimit, itemsLimit, DownloadDeletePolicy.NEVER, 0, now).map { it.id }
        )

        val sourceGlobal = fakeSource("s6", FeedSourceEntity.TYPE_PODCAST_RSS, deletePolicy = DownloadDeletePolicy.USE_GLOBAL)
        val itemsGlobal = listOf(
            fakeItem("g-old", "s6", MediaItemEntity.TYPE_PODCAST, 1_000L, MediaItemEntity.DOWNLOAD_DOWNLOADED, downloadedAt = now - 8L * dayMs)
        )
        assertEquals(
            listOf("g-old"),
            StorageRetentionPolicy.selectDownloadsToDeleteForSource(sourceGlobal, itemsGlobal, DownloadDeletePolicy.AFTER_7_DAYS, 0, now).map { it.id }
        )

        val sourceNever = fakeSource("s7", FeedSourceEntity.TYPE_PODCAST_RSS, deletePolicy = DownloadDeletePolicy.NEVER)
        assertTrue(
            StorageRetentionPolicy.selectDownloadsToDeleteForSource(sourceNever, itemsGlobal.map { it.copy(sourceId = "s7") }, DownloadDeletePolicy.AFTER_24_HOURS, 0, now).isEmpty()
        )
    }

    private fun fakeSource(
        id: String,
        type: String,
        autoDownloadEnabled: Boolean = false,
        autoDownloadCount: Int = 1,
        deletePolicy: DownloadDeletePolicy = DownloadDeletePolicy.USE_GLOBAL
    ) = FeedSourceEntity(
        id = id,
        type = type,
        title = "Source $id",
        url = "https://example.com/$id",
        artworkUrl = null,
        lastSyncedAt = 0L,
        autoDownloadEnabled = autoDownloadEnabled,
        autoDownloadCount = autoDownloadCount,
        deletePolicy = deletePolicy.id
    )

    private fun fakeItem(
        id: String,
        sourceId: String,
        type: String,
        publishedAt: Long,
        downloadStatus: String = MediaItemEntity.DOWNLOAD_NONE,
        isPlayed: Boolean = false,
        downloadedAt: Long = 0L
    ) = MediaItemEntity(
        id = id,
        sourceId = sourceId,
        type = type,
        title = "Title $id",
        author = "Author",
        artworkUrl = null,
        durationMs = 60_000L,
        publishedAt = publishedAt,
        remoteUrl = "https://example.com/$id.mp3",
        downloadStatus = downloadStatus,
        isPlayed = isPlayed,
        downloadedAt = downloadedAt
    )
}
