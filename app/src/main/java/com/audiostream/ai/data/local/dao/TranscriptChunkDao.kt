package com.audiostream.ai.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.audiostream.ai.data.local.entity.TranscriptChunkEntity

@Dao
interface TranscriptChunkDao {
    @Query("SELECT * FROM transcript_chunks WHERE mediaItemId = :mediaItemId ORDER BY chunkIndex ASC")
    suspend fun getForMedia(mediaItemId: String): List<TranscriptChunkEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(chunks: List<TranscriptChunkEntity>)

    @Query("DELETE FROM transcript_chunks WHERE mediaItemId = :mediaItemId")
    suspend fun deleteForMedia(mediaItemId: String)

    @Transaction
    suspend fun replaceChunks(mediaItemId: String, chunks: List<TranscriptChunkEntity>) {
        deleteForMedia(mediaItemId)
        if (chunks.isNotEmpty()) {
            insertAll(chunks)
        }
    }
}
