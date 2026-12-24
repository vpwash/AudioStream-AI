package com.audiostream.ai.data.work

import com.audiostream.ai.data.local.entity.MediaItemEntity

object AutoDownloadPolicy {

    fun selectNewestPodcastsToDownload(items: List<MediaItemEntity>): List<MediaItemEntity> {
        return items
            .asSequence()
            .filter { it.type == MediaItemEntity.TYPE_PODCAST && it.publishedAt > 0L }
            .groupBy { it.sourceId }
            .values
            .mapNotNull { sourceItems ->
                sourceItems.maxByOrNull { it.publishedAt }
            }
            .filter {
                it.downloadStatus == MediaItemEntity.DOWNLOAD_NONE ||
                    it.downloadStatus == MediaItemEntity.DOWNLOAD_FAILED
            }
            .toList()
    }
}

object StorageRetentionPolicy {

    fun selectDownloadsToPrune(
        downloadedForSource: List<MediaItemEntity>,
        maxKeptPerFeed: Int,
        activePlayingMediaId: String? = null
    ): List<MediaItemEntity> {
        if (maxKeptPerFeed <= 0) return emptyList()
        val sortedNewestFirst = downloadedForSource
            .filter { it.downloadStatus == MediaItemEntity.DOWNLOAD_DOWNLOADED }
            .sortedByDescending { it.publishedAt }
        if (sortedNewestFirst.size <= maxKeptPerFeed) return emptyList()

        return sortedNewestFirst
            .drop(maxKeptPerFeed)
            .filter { it.id != activePlayingMediaId }
    }
}
