package com.audiostream.ai.data.work

import com.audiostream.ai.data.local.DownloadDeletePolicy
import com.audiostream.ai.data.local.entity.FeedSourceEntity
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

    fun selectEpisodesToDownloadForSource(
        source: FeedSourceEntity,
        items: List<MediaItemEntity>,
        globalAutoDownloadPodcasts: Boolean,
        globalDefaultCount: Int
    ): List<MediaItemEntity> {
        val enabled = source.autoDownloadEnabled ||
            (globalAutoDownloadPodcasts && source.type == FeedSourceEntity.TYPE_PODCAST_RSS)
        if (!enabled) return emptyList()

        val count = if (source.autoDownloadEnabled) {
            source.autoDownloadCount.coerceAtLeast(1)
        } else {
            globalDefaultCount.coerceAtLeast(1)
        }

        return items
            .asSequence()
            .filter { it.sourceId == source.id && it.publishedAt > 0L }
            .sortedByDescending { it.publishedAt }
            .take(count)
            .filter {
                !it.isPlayed && (
                    it.downloadStatus == MediaItemEntity.DOWNLOAD_NONE ||
                        it.downloadStatus == MediaItemEntity.DOWNLOAD_FAILED
                    )
            }
            .toList()
    }
}

object StorageRetentionPolicy {
    private const val HOUR_MS = 3_600_000L
    private const val DAY_MS = 86_400_000L

    fun resolveEffectiveDeletePolicy(
        channelPolicyId: String,
        globalPolicy: DownloadDeletePolicy
    ): DownloadDeletePolicy {
        val parsed = DownloadDeletePolicy.fromId(channelPolicyId)
        return if (parsed == DownloadDeletePolicy.USE_GLOBAL) globalPolicy else parsed
    }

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

    fun selectDownloadsToDeleteForSource(
        source: FeedSourceEntity,
        downloadedItems: List<MediaItemEntity>,
        globalPolicy: DownloadDeletePolicy,
        globalMaxKeptPerFeed: Int,
        nowMs: Long,
        activePlayingMediaId: String? = null
    ): List<MediaItemEntity> {
        val candidates = downloadedItems.filter {
            it.sourceId == source.id &&
                it.downloadStatus == MediaItemEntity.DOWNLOAD_DOWNLOADED
        }
        if (candidates.isEmpty()) return emptyList()

        val effectivePolicy = resolveEffectiveDeletePolicy(source.deletePolicy, globalPolicy)
        val byPolicy = when (effectivePolicy) {
            DownloadDeletePolicy.AFTER_PLAYED -> candidates.filter { it.isPlayed }
            DownloadDeletePolicy.AFTER_24_HOURS -> candidates.filter {
                (nowMs - effectiveDownloadTimestamp(it)) >= 24L * HOUR_MS
            }
            DownloadDeletePolicy.AFTER_7_DAYS -> candidates.filter {
                (nowMs - effectiveDownloadTimestamp(it)) >= 7L * DAY_MS
            }
            DownloadDeletePolicy.AFTER_30_DAYS -> candidates.filter {
                (nowMs - effectiveDownloadTimestamp(it)) >= 30L * DAY_MS
            }
            DownloadDeletePolicy.KEEP_LIMIT_ONLY -> selectDownloadsToPrune(
                downloadedForSource = candidates,
                maxKeptPerFeed = source.autoDownloadCount.coerceAtLeast(1),
                activePlayingMediaId = activePlayingMediaId
            )
            DownloadDeletePolicy.NEVER,
            DownloadDeletePolicy.USE_GLOBAL -> emptyList()
        }

        val byGlobalMaxKept = selectDownloadsToPrune(
            downloadedForSource = candidates,
            maxKeptPerFeed = globalMaxKeptPerFeed,
            activePlayingMediaId = activePlayingMediaId
        )

        return (byPolicy + byGlobalMaxKept)
            .distinctBy { it.id }
            .filter { it.id != activePlayingMediaId }
    }

    private fun effectiveDownloadTimestamp(item: MediaItemEntity): Long {
        return item.downloadedAt.takeIf { it > 0L } ?: item.publishedAt
    }
}
