package com.audiostream.ai.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.audiostream.ai.data.local.entity.SkipSegmentEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SkipSegmentDao {
    @Query("SELECT * FROM skip_segments WHERE mediaItemId = :mediaItemId ORDER BY startMs ASC")
    fun observeForMedia(mediaItemId: String): Flow<List<SkipSegmentEntity>>

    @Query("SELECT * FROM skip_segments WHERE mediaItemId = :mediaItemId ORDER BY startMs ASC")
    suspend fun getForMedia(mediaItemId: String): List<SkipSegmentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(segments: List<SkipSegmentEntity>)

    @Query("DELETE FROM skip_segments WHERE mediaItemId = :mediaItemId AND source = :source")
    suspend fun deleteBySource(mediaItemId: String, source: String)

    @Query("UPDATE skip_segments SET isEnabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)

    @Transaction
    suspend fun replaceSegmentsForSource(
        mediaItemId: String,
        source: String,
        segments: List<SkipSegmentEntity>
    ) {
        deleteBySource(mediaItemId, source)
        if (segments.isNotEmpty()) {
            insertAll(segments)
        }
    }
}
