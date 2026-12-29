package com.audiostream.ai.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.audiostream.ai.data.local.DownloadDeletePolicy

@Entity(tableName = "feed_sources")
data class FeedSourceEntity(
    @PrimaryKey val id: String,
    val type: String, // PODCAST_RSS | YOUTUBE_CHANNEL | YOUTUBE_PLAYLIST
    val title: String,
    val url: String,
    val artworkUrl: String?,
    val lastSyncedAt: Long,
    val playbackSpeed: Float? = null,
    val introSkipSec: Int = 0,
    val outroSkipSec: Int = 0,
    val autoDownloadEnabled: Boolean = false,
    val autoDownloadCount: Int = 1,
    val deletePolicy: String = DownloadDeletePolicy.USE_GLOBAL.id,
    val preferVideo: Boolean = false
) {
    companion object {
        const val TYPE_PODCAST_RSS = "PODCAST_RSS"
        const val TYPE_YOUTUBE_CHANNEL = "YOUTUBE_CHANNEL"
        const val TYPE_YOUTUBE_PLAYLIST = "YOUTUBE_PLAYLIST"
    }
}
