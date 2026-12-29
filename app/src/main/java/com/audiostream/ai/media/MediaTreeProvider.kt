package com.audiostream.ai.media

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.audiostream.ai.data.local.AppDatabase
import com.audiostream.ai.data.local.entity.FeedSourceEntity
import com.audiostream.ai.data.local.entity.MediaItemEntity
import com.audiostream.ai.ui.home.QueueOrganizer

class MediaTreeProvider(
    private val database: AppDatabase
) {
    fun getRootItem(): MediaItem {
        return buildBrowsableItem(
            mediaId = ROOT_ID,
            title = "AudioStream AI",
            mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED
        )
    }

    suspend fun getChildren(parentId: String): List<MediaItem> {
        return when (parentId) {
            ROOT_ID -> listOf(
                buildBrowsableItem(TAB_QUEUE, "Up Next / Active Queue", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS),
                buildBrowsableItem(TAB_PODCASTS, "Subscribed Podcasts", MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS),
                buildBrowsableItem(TAB_YOUTUBE, "YouTube Channels & Saved Audio", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
            )

            TAB_QUEUE -> {
                QueueOrganizer.limitLatestPerSource(database.mediaDao().getAll())
                    .take(50)
                    .map { it.toMedia3Item() }
            }

            TAB_PODCASTS -> {
                database.feedDao()
                    .getByType(FeedSourceEntity.TYPE_PODCAST_RSS)
                    .map { it.toBrowsableMediaItem(MediaMetadata.MEDIA_TYPE_PODCAST) }
            }

            TAB_YOUTUBE -> {
                val ytSources = database.feedDao().getAll().filter {
                    it.type == FeedSourceEntity.TYPE_YOUTUBE_CHANNEL ||
                        it.type == FeedSourceEntity.TYPE_YOUTUBE_PLAYLIST
                }
                ytSources.map { it.toBrowsableMediaItem(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED) }
            }

            else -> {
                if (parentId.startsWith(SOURCE_PREFIX)) {
                    val sourceId = parentId.removePrefix(SOURCE_PREFIX)
                    database.mediaDao().getBySource(sourceId).map { it.toMedia3Item() }
                } else {
                    emptyList()
                }
            }
        }
    }

    suspend fun getItem(mediaId: String): MediaItem? {
        return when (mediaId) {
            ROOT_ID -> getRootItem()
            TAB_QUEUE -> buildBrowsableItem(TAB_QUEUE, "Up Next / Active Queue", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS)
            TAB_PODCASTS -> buildBrowsableItem(TAB_PODCASTS, "Subscribed Podcasts", MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS)
            TAB_YOUTUBE -> buildBrowsableItem(TAB_YOUTUBE, "YouTube Channels & Saved Audio", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
            else -> {
                if (mediaId.startsWith(SOURCE_PREFIX)) {
                    val source = database.feedDao().getById(mediaId.removePrefix(SOURCE_PREFIX))
                    source?.toBrowsableMediaItem(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                } else {
                    database.mediaDao().getById(mediaId)?.toMedia3Item()
                }
            }
        }
    }

    private fun buildBrowsableItem(
        mediaId: String,
        title: String,
        mediaType: Int,
        artworkUrl: String? = null
    ): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setMediaType(mediaType)
            .apply {
                if (!artworkUrl.isNullOrBlank()) {
                    setArtworkUri(Uri.parse(artworkUrl))
                }
            }
            .build()
        return MediaItem.Builder()
            .setMediaId(mediaId)
            .setMediaMetadata(metadata)
            .build()
    }

    private fun FeedSourceEntity.toBrowsableMediaItem(mediaType: Int): MediaItem {
        return buildBrowsableItem(
            mediaId = "$SOURCE_PREFIX$id",
            title = title,
            mediaType = mediaType,
            artworkUrl = artworkUrl
        )
    }

    companion object {
        const val ROOT_ID = "root_media_id"
        const val TAB_QUEUE = "tab_queue"
        const val TAB_PODCASTS = "tab_podcasts"
        const val TAB_YOUTUBE = "tab_youtube"
        private const val SOURCE_PREFIX = "source:"

        fun MediaItemEntity.toMedia3Item(resolvedUri: String? = null): MediaItem {
            val metadata = MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(author)
                .setSubtitle(if (type == MediaItemEntity.TYPE_YOUTUBE) "YouTube Audio" else "Podcast")
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setMediaType(
                    if (type == MediaItemEntity.TYPE_PODCAST) {
                        MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE
                    } else {
                        MediaMetadata.MEDIA_TYPE_MUSIC
                    }
                )
                .apply {
                    if (!artworkUrl.isNullOrBlank()) {
                        setArtworkUri(Uri.parse(artworkUrl))
                    }
                    if (durationMs > 0L) {
                        setDurationMs(durationMs)
                    }
                }
                .build()

            val builder = MediaItem.Builder()
                .setMediaId(id)
                .setMediaMetadata(metadata)

            if (!resolvedUri.isNullOrBlank()) {
                val parsedUri = Uri.parse(resolvedUri)
                builder.setUri(parsedUri)
                builder.setRequestMetadata(
                    MediaItem.RequestMetadata.Builder()
                        .setMediaUri(parsedUri)
                        .build()
                )
            } else if (localFilePath != null) {
                builder.setUri(Uri.parse("file://$localFilePath"))
            }

            return builder.build()
        }
    }
}
