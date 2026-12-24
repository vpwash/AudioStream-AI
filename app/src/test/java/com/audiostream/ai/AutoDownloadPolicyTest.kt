package com.audiostream.ai.data.work

import com.audiostream.ai.data.local.entity.MediaItemEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoDownloadPolicyTest {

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
            fakeItem(
                id = "done",
                sourceId = "feed-done",
                type = MediaItemEntity.TYPE_PODCAST,
                publishedAt = 5_000L,
                downloadStatus = MediaItemEntity.DOWNLOAD_DOWNLOADED
            ),
            fakeItem(
                id = "busy",
                sourceId = "feed-busy",
                type = MediaItemEntity.TYPE_PODCAST,
                publishedAt = 5_000L,
                downloadStatus = MediaItemEntity.DOWNLOAD_DOWNLOADING
            ),
            fakeItem(
                id = "failed",
                sourceId = "feed-failed",
                type = MediaItemEntity.TYPE_PODCAST,
                publishedAt = 5_000L,
                downloadStatus = MediaItemEntity.DOWNLOAD_FAILED
            ),
            fakeItem(
                id = "none",
                sourceId = "feed-none",
                type = MediaItemEntity.TYPE_PODCAST,
                publishedAt = 5_000L,
                downloadStatus = MediaItemEntity.DOWNLOAD_NONE
            )
        )

        val selected = AutoDownloadPolicy.selectNewestPodcastsToDownload(items).map { it.id }.toSet()
        assertEquals(setOf("failed", "none"), selected)
    }

    private fun fakeItem(
        id: String,
        sourceId: String,
        type: String,
        publishedAt: Long,
        downloadStatus: String = MediaItemEntity.DOWNLOAD_NONE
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
        downloadStatus = downloadStatus
    )
}
