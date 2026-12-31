package com.audiostream.ai.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "media_items",
    foreignKeys = [
        ForeignKey(
            entity = FeedSourceEntity::class,
            parentColumns = ["id"],
            childColumns = ["sourceId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("sourceId")]
)
data class MediaItemEntity(
    @PrimaryKey val id: String,
    val sourceId: String,
    val type: String, // PODCAST | YOUTUBE
    val title: String,
    val author: String,
    val artworkUrl: String?,
    val durationMs: Long,
    val publishedAt: Long,
    val remoteUrl: String,
    val localFilePath: String? = null,
    val downloadStatus: String = DOWNLOAD_NONE,
    val transcriptionStatus: String = TRANSCRIPTION_PENDING,
    val adScanStatus: String = AD_SCAN_PENDING,
    val lastPositionMs: Long = 0L,
    val isPlayed: Boolean = false,
    val queueOrder: Long = 0L,
    val aiSummaryJson: String? = null,
    val downloadedAt: Long = 0L,
    val transcriptUrl: String? = null,
    val transcriptMimeType: String? = null,
    val description: String? = null
) {
    companion object {
        const val TYPE_PODCAST = "PODCAST"
        const val TYPE_YOUTUBE = "YOUTUBE"

        const val DOWNLOAD_NONE = "NONE"
        const val DOWNLOAD_DOWNLOADING = "DOWNLOADING"
        const val DOWNLOAD_DOWNLOADED = "DOWNLOADED"
        const val DOWNLOAD_FAILED = "FAILED"

        const val TRANSCRIPTION_PENDING = "PENDING"
        const val TRANSCRIPTION_TRANSCRIBING = "TRANSCRIBING"
        const val TRANSCRIPTION_TRANSCRIBED = "TRANSCRIBED"
        const val TRANSCRIPTION_FAILED = "FAILED"

        const val AD_SCAN_PENDING = "PENDING"
        const val AD_SCAN_SCANNED = "SCANNED"
        const val AD_SCAN_FAILED = "FAILED"
    }
}
