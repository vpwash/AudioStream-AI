package com.audiostream.ai.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.audiostream.ai.data.local.entity.MediaItemEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MediaDao {
    @Query("SELECT * FROM media_items ORDER BY publishedAt DESC")
    fun observeAll(): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items ORDER BY publishedAt DESC")
    suspend fun getAll(): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE type = :type ORDER BY publishedAt DESC")
    suspend fun getByType(type: String): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE sourceId = :sourceId ORDER BY publishedAt DESC")
    suspend fun getBySource(sourceId: String): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): MediaItemEntity?

    @Query("SELECT * FROM media_items WHERE id = :id LIMIT 1")
    fun observeById(id: String): Flow<MediaItemEntity?>

    @Query("SELECT * FROM media_items WHERE transcriptionStatus = 'TRANSCRIBED' AND adScanStatus = 'PENDING' ORDER BY publishedAt DESC")
    fun observePendingAdScan(): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items WHERE transcriptionStatus = 'TRANSCRIBED' AND adScanStatus = 'PENDING' ORDER BY publishedAt DESC")
    suspend fun getPendingAdScan(): List<MediaItemEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(items: List<MediaItemEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: MediaItemEntity)

    @Query("UPDATE media_items SET downloadStatus = :status, localFilePath = :localFilePath, downloadedAt = :downloadedAt WHERE id = :id")
    suspend fun updateDownloadState(
        id: String,
        status: String,
        localFilePath: String?,
        downloadedAt: Long = 0L
    )

    @Query("UPDATE media_items SET transcriptionStatus = :status WHERE id = :id")
    suspend fun updateTranscriptionStatus(id: String, status: String)

    @Query("UPDATE media_items SET adScanStatus = :status WHERE id = :id")
    suspend fun updateAdScanStatus(id: String, status: String)

    @Query("UPDATE media_items SET lastPositionMs = :positionMs WHERE id = :id")
    suspend fun updateLastPosition(id: String, positionMs: Long)

    @Query("UPDATE media_items SET isPlayed = :isPlayed WHERE id = :id")
    suspend fun updatePlayedStatus(id: String, isPlayed: Boolean)

    @Query("UPDATE media_items SET queueOrder = :queueOrder WHERE id = :id")
    suspend fun updateQueueOrder(id: String, queueOrder: Long)

    @Query("UPDATE media_items SET aiSummaryJson = :summaryJson WHERE id = :id")
    suspend fun updateAiSummaryJson(id: String, summaryJson: String?)

    @Query("UPDATE media_items SET transcriptUrl = :url, transcriptMimeType = :mimeType WHERE id = :id")
    suspend fun updateTranscriptMetadata(id: String, url: String?, mimeType: String?)

    @Query("UPDATE media_items SET description = :description WHERE id = :id")
    suspend fun updateDescription(id: String, description: String?)

    @Query(
        "SELECT * FROM media_items WHERE (downloadStatus = 'DOWNLOADED' OR transcriptUrl IS NOT NULL) " +
            "AND transcriptionStatus IN ('PENDING', 'FAILED') ORDER BY publishedAt DESC"
    )
    suspend fun getDownloadedPendingTranscription(): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE sourceId = :sourceId AND downloadStatus = 'DOWNLOADED' ORDER BY publishedAt DESC")
    suspend fun getDownloadedBySource(sourceId: String): List<MediaItemEntity>

    @Query("SELECT MIN(queueOrder) FROM media_items")
    suspend fun getMinQueueOrder(): Long?

    @Query("DELETE FROM media_items WHERE id = :id")
    suspend fun deleteById(id: String)
}
