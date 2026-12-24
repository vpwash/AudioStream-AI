package com.audiostream.ai.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.audiostream.ai.data.local.entity.FeedSourceEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FeedDao {
    @Query("SELECT * FROM feed_sources ORDER BY title COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<FeedSourceEntity>>

    @Query("SELECT * FROM feed_sources ORDER BY title COLLATE NOCASE ASC")
    suspend fun getAll(): List<FeedSourceEntity>

    @Query("SELECT * FROM feed_sources WHERE type = :type ORDER BY title COLLATE NOCASE ASC")
    suspend fun getByType(type: String): List<FeedSourceEntity>

    @Query("SELECT * FROM feed_sources WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): FeedSourceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(source: FeedSourceEntity)

    @Delete
    suspend fun delete(source: FeedSourceEntity)

    @Query("UPDATE feed_sources SET lastSyncedAt = :timestamp WHERE id = :id")
    suspend fun updateLastSynced(id: String, timestamp: Long)

    @Query("UPDATE feed_sources SET playbackSpeed = :playbackSpeed, introSkipSec = :introSkipSec, outroSkipSec = :outroSkipSec WHERE id = :id")
    suspend fun updateShowDefaults(
        id: String,
        playbackSpeed: Float?,
        introSkipSec: Int,
        outroSkipSec: Int
    )
}
