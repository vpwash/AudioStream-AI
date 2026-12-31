package com.audiostream.ai.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.audiostream.ai.data.local.dao.FeedDao
import com.audiostream.ai.data.local.dao.MediaDao
import com.audiostream.ai.data.local.dao.SkipSegmentDao
import com.audiostream.ai.data.local.dao.TranscriptChunkDao
import com.audiostream.ai.data.local.entity.FeedSourceEntity
import com.audiostream.ai.data.local.entity.MediaItemEntity
import com.audiostream.ai.data.local.entity.SkipSegmentEntity
import com.audiostream.ai.data.local.entity.TranscriptChunkEntity

@Database(
    entities = [
        FeedSourceEntity::class,
        MediaItemEntity::class,
        SkipSegmentEntity::class,
        TranscriptChunkEntity::class
    ],
    version = 6,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun feedDao(): FeedDao
    abstract fun mediaDao(): MediaDao
    abstract fun skipSegmentDao(): SkipSegmentDao
    abstract fun transcriptChunkDao(): TranscriptChunkDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE feed_sources ADD COLUMN playbackSpeed REAL DEFAULT NULL")
                db.execSQL("ALTER TABLE feed_sources ADD COLUMN introSkipSec INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE feed_sources ADD COLUMN outroSkipSec INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE media_items ADD COLUMN isPlayed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE media_items ADD COLUMN queueOrder INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE media_items ADD COLUMN aiSummaryJson TEXT DEFAULT NULL")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE feed_sources ADD COLUMN autoDownloadEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE feed_sources ADD COLUMN autoDownloadCount INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE feed_sources ADD COLUMN deletePolicy TEXT NOT NULL DEFAULT 'USE_GLOBAL'")
                db.execSQL("ALTER TABLE media_items ADD COLUMN downloadedAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE media_items ADD COLUMN transcriptUrl TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE media_items ADD COLUMN transcriptMimeType TEXT DEFAULT NULL")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE feed_sources ADD COLUMN preferVideo INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE media_items ADD COLUMN description TEXT DEFAULT NULL")
            }
        }

        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "audiostream_ai.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
