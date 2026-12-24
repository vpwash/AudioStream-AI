package com.audiostream.ai.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "skip_segments",
    foreignKeys = [
        ForeignKey(
            entity = MediaItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["mediaItemId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("mediaItemId")]
)
data class SkipSegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val mediaItemId: String,
    val startMs: Long,
    val endMs: Long,
    val source: String, // SPONSORBLOCK | AICORE_AD
    val label: String,  // sponsor | selfpromo | interaction | intro | outro | host_ad_read
    val isEnabled: Boolean = true
) {
    companion object {
        const val SOURCE_SPONSORBLOCK = "SPONSORBLOCK"
        const val SOURCE_AICORE_AD = "AICORE_AD"
    }
}
