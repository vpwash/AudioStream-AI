package com.audiostream.ai.ui.home

import com.audiostream.ai.data.local.QueueSortOrder
import com.audiostream.ai.data.local.entity.MediaItemEntity
import com.audiostream.ai.data.remote.YouTubeRepository

object QueueOrganizer {
    const val MAX_ITEMS_PER_SOURCE = 5

    fun limitLatestPerSource(
        items: List<MediaItemEntity>,
        maxPerSource: Int = MAX_ITEMS_PER_SOURCE,
        uncappedSourceIds: Set<String> = setOf(YouTubeRepository.SINGLE_VIDEOS_SOURCE_ID)
    ): List<MediaItemEntity> {
        if (maxPerSource <= 0) return emptyList()
        val allowedIds = items
            .groupBy { it.sourceId }
            .flatMap { (sourceId, sourceItems) ->
                if (sourceId in uncappedSourceIds) {
                    sourceItems.map { it.id }
                } else {
                    sourceItems
                        .sortedByDescending { it.publishedAt }
                        .take(maxPerSource)
                        .map { it.id }
                }
            }
            .toSet()
        return items.filter { it.id in allowedIds }
    }

    fun buildQueueView(
        allItems: List<MediaItemEntity>,
        filter: QueueFilter,
        selectedSourceId: String?,
        sortOrder: QueueSortOrder,
        hidePlayed: Boolean
    ): List<MediaItemEntity> {
        val base = if (selectedSourceId != null) {
            val channelItems = allItems.filter { it.sourceId == selectedSourceId }
            if (filter == QueueFilter.DOWNLOADED) {
                channelItems.filter { it.downloadStatus == MediaItemEntity.DOWNLOAD_DOWNLOADED }
            } else {
                channelItems
            }
        } else {
            val cappedItems = limitLatestPerSource(allItems)
            when (filter) {
                QueueFilter.ALL -> cappedItems
                QueueFilter.PODCASTS -> cappedItems.filter { it.type == MediaItemEntity.TYPE_PODCAST }
                QueueFilter.YOUTUBE -> cappedItems.filter { it.type == MediaItemEntity.TYPE_YOUTUBE }
                QueueFilter.DOWNLOADED -> allItems.filter { it.downloadStatus == MediaItemEntity.DOWNLOAD_DOWNLOADED }
            }
        }
        return sortQueue(items = base, sortOrder = sortOrder, hidePlayed = hidePlayed)
    }

    fun sortQueue(
        items: List<MediaItemEntity>,
        sortOrder: QueueSortOrder,
        hidePlayed: Boolean
    ): List<MediaItemEntity> {
        val visible = if (hidePlayed) items.filterNot { it.isPlayed } else items

        return when (sortOrder) {
            QueueSortOrder.NEWEST_FIRST -> visible.sortedWith(
                compareBy<MediaItemEntity> { if (it.queueOrder < 0L) 0 else 1 }
                    .thenBy { if (it.queueOrder < 0L) it.queueOrder else 0L }
                    .thenByDescending { it.publishedAt }
            )

            QueueSortOrder.UNPLAYED_FIRST -> visible.sortedWith(
                compareBy<MediaItemEntity> { it.isPlayed }
                    .thenBy { if (it.queueOrder < 0L) 0 else 1 }
                    .thenBy { if (it.queueOrder < 0L) it.queueOrder else 0L }
                    .thenByDescending { it.publishedAt }
            )

            QueueSortOrder.SHORTEST_FIRST -> visible.sortedWith(
                compareBy<MediaItemEntity> { if (it.durationMs > 0L) 0 else 1 }
                    .thenBy { if (it.durationMs > 0L) it.durationMs else Long.MAX_VALUE }
                    .thenByDescending { it.publishedAt }
            )

            QueueSortOrder.CUSTOM -> visible.sortedWith(
                compareBy<MediaItemEntity> { it.queueOrder }
                    .thenByDescending { it.publishedAt }
            )
        }
    }
}
