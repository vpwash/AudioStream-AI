package com.audiostream.ai.data

import android.content.Context
import com.audiostream.ai.data.local.AppDatabase
import com.audiostream.ai.data.local.AppPreferences
import com.audiostream.ai.data.local.entity.FeedSourceEntity
import com.audiostream.ai.data.local.entity.MediaItemEntity
import com.audiostream.ai.data.local.entity.SkipSegmentEntity
import com.audiostream.ai.ai.TranscriptionWorker
import com.audiostream.ai.data.remote.PodcastRssParser
import com.audiostream.ai.data.remote.PodcastSearchApi
import com.audiostream.ai.data.remote.SearchScope
import com.audiostream.ai.data.remote.SourceSearchMerger
import com.audiostream.ai.data.remote.SourceSearchResult
import com.audiostream.ai.data.remote.SponsorBlockApi
import com.audiostream.ai.data.remote.YouTubeLazyUri
import com.audiostream.ai.data.remote.YouTubeRepository
import com.audiostream.ai.data.work.AutoDownloadPolicy
import com.audiostream.ai.data.work.EpisodeDownloadWorker
import com.audiostream.ai.data.work.PodcastSyncWorker
import com.audiostream.ai.data.work.StorageRetentionPolicy
import com.audiostream.ai.ui.home.QueueOrganizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.InputStream

class AudioStreamRepository(
    private val context: Context,
    private val database: AppDatabase,
    private val preferences: AppPreferences,
    private val okHttpClient: OkHttpClient,
    private val rssParser: PodcastRssParser,
    private val podcastSearchApi: PodcastSearchApi,
    private val youTubeRepository: YouTubeRepository,
    private val sponsorBlockApi: SponsorBlockApi
) {
    private val feedDao = database.feedDao()
    private val mediaDao = database.mediaDao()
    private val skipSegmentDao = database.skipSegmentDao()
    private val transcriptChunkDao = database.transcriptChunkDao()

    fun observeFeeds(): Flow<List<FeedSourceEntity>> = feedDao.observeAll()
    fun observeMediaItems(): Flow<List<MediaItemEntity>> = mediaDao.observeAll()
    fun observeMediaItem(mediaId: String): Flow<MediaItemEntity?> = mediaDao.observeById(mediaId)
    fun observePendingAdScan(): Flow<List<MediaItemEntity>> = mediaDao.observePendingAdScan()
    fun observeSkipSegments(mediaItemId: String): Flow<List<SkipSegmentEntity>> =
        skipSegmentDao.observeForMedia(mediaItemId)

    suspend fun getMediaItem(mediaId: String): MediaItemEntity? = mediaDao.getById(mediaId)
    suspend fun getFeedSource(sourceId: String): FeedSourceEntity? = feedDao.getById(sourceId)

    suspend fun updateShowDefaults(
        sourceId: String,
        playbackSpeed: Float?,
        introSkipSec: Int,
        outroSkipSec: Int
    ) = withContext(Dispatchers.IO) {
        feedDao.updateShowDefaults(
            id = sourceId,
            playbackSpeed = playbackSpeed?.coerceIn(0.75f, 2.5f),
            introSkipSec = introSkipSec.coerceIn(0, 600),
            outroSkipSec = outroSkipSec.coerceIn(0, 600)
        )
    }

    suspend fun searchSources(query: String, scope: SearchScope): Result<List<SourceSearchResult>> =
        withContext(Dispatchers.IO) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return@withContext Result.success(emptyList())

            runCatching {
                when (scope) {
                    SearchScope.PODCASTS -> podcastSearchApi.searchPodcasts(trimmed)
                    SearchScope.YOUTUBE_CHANNELS -> youTubeRepository.searchChannels(trimmed)
                    SearchScope.YOUTUBE_VIDEOS -> youTubeRepository.searchVideos(trimmed)
                    SearchScope.ALL -> coroutineScope {
                        val podcastsDeferred = async {
                            runCatching { podcastSearchApi.searchPodcasts(trimmed, limit = 15) }
                        }
                        val channelsDeferred = async {
                            runCatching { youTubeRepository.searchChannels(trimmed) }
                        }
                        val podcastsRes = podcastsDeferred.await()
                        val channelsRes = channelsDeferred.await()
                        if (podcastsRes.isFailure && channelsRes.isFailure) {
                            throw podcastsRes.exceptionOrNull()
                                ?: channelsRes.exceptionOrNull()
                                ?: IllegalStateException("Search failed")
                        }
                        SourceSearchMerger.interleave(
                            podcastsRes.getOrDefault(emptyList()),
                            channelsRes.getOrDefault(emptyList())
                        )
                    }
                }
            }
        }

    suspend fun addSourceFromUrl(rawUrl: String): Result<FeedSourceEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val url = rawUrl.trim()
            require(url.startsWith("http://") || url.startsWith("https://")) {
                "URL must start with http:// or https://"
            }
            if (YouTubeRepository.isYouTubeUrl(url)) {
                val parsed = youTubeRepository.fetchFromUrl(url)
                feedDao.upsert(parsed.source)
                mediaDao.insertAllIgnore(parsed.items)
                parsed.source
            } else {
                addOrRefreshRss(url, existingSourceId = null)
            }
        }
    }

    suspend fun importOpml(inputStream: InputStream): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val entries = rssParser.parseOpml(inputStream)
            var imported = 0
            for (entry in entries) {
                try {
                    addOrRefreshRss(entry.xmlUrl, existingSourceId = null)
                    imported++
                } catch (_: Exception) {
                    // Continue importing remaining feeds
                }
            }
            imported
        }
    }

    suspend fun refreshFeedById(sourceId: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val source = feedDao.getById(sourceId)
                ?: throw IllegalStateException("Feed source not found")
            if (source.type == FeedSourceEntity.TYPE_PODCAST_RSS) {
                addOrRefreshRss(source.url, existingSourceId = source.id)
                mediaDao.getBySource(source.id).size
            } else if (source.id != YouTubeRepository.SINGLE_VIDEOS_SOURCE_ID) {
                val parsed = youTubeRepository.fetchFromUrl(source.url)
                feedDao.upsert(parsed.source.copy(id = source.id, lastSyncedAt = System.currentTimeMillis()))
                mediaDao.insertAllIgnore(parsed.items.map { it.copy(sourceId = source.id) })
                mediaDao.getBySource(source.id).size
            } else {
                mediaDao.getBySource(source.id).size
            }
        }
    }

    suspend fun refreshAllFeeds(): Int = withContext(Dispatchers.IO) {
        var refreshed = 0
        val sources = feedDao.getAll()
        for (source in sources) {
            try {
                if (source.type == FeedSourceEntity.TYPE_PODCAST_RSS) {
                    addOrRefreshRss(source.url, existingSourceId = source.id)
                    refreshed++
                } else if (source.id != YouTubeRepository.SINGLE_VIDEOS_SOURCE_ID) {
                    val parsed = youTubeRepository.fetchFromUrl(source.url)
                    feedDao.upsert(parsed.source.copy(id = source.id, lastSyncedAt = System.currentTimeMillis()))
                    mediaDao.insertAllIgnore(parsed.items.map { it.copy(sourceId = source.id) })
                    refreshed++
                }
            } catch (_: Exception) {
                // Skip failing feed without aborting refresh of remaining feeds
            }
        }
        refreshed
    }

    suspend fun refreshPodcastFeeds(): Int = withContext(Dispatchers.IO) {
        var refreshed = 0
        val sources = feedDao.getByType(FeedSourceEntity.TYPE_PODCAST_RSS)
        for (source in sources) {
            try {
                addOrRefreshRss(source.url, existingSourceId = source.id)
                refreshed++
            } catch (_: Exception) {
                // Skip failing feed without aborting refresh of remaining feeds
            }
        }
        refreshed
    }

    suspend fun enqueueAutoDownloadsForNewestPodcasts(): Int = withContext(Dispatchers.IO) {
        val items = mediaDao.getByType(MediaItemEntity.TYPE_PODCAST)
        val candidates = AutoDownloadPolicy.selectNewestPodcastsToDownload(items)
        for (candidate in candidates) {
            enqueueDownload(candidate.id)
        }
        candidates.size
    }

    fun syncAutoDownloadSchedule() {
        PodcastSyncWorker.syncSchedule(
            context = context,
            enabled = preferences.autoDownloadNewestPodcasts.value,
            wifiOnly = preferences.wifiOnlyDownloads.value
        )
    }

    private suspend fun addOrRefreshRss(url: String, existingSourceId: String?): FeedSourceEntity {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "AudioStreamAI/1.0 (Android)")
            .build()

        val parsed = okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("RSS fetch failed with HTTP ${response.code}")
            }
            val body = response.body ?: throw IllegalStateException("Empty RSS body")
            body.byteStream().use { stream ->
                rssParser.parseRss(stream, url, existingSourceId)
            }
        }
        feedDao.upsert(parsed.source)
        mediaDao.insertAllIgnore(parsed.episodes)
        if (preferences.autoDownloadNewestPodcasts.value) {
            val persisted = mediaDao.getBySource(parsed.source.id)
            for (candidate in AutoDownloadPolicy.selectNewestPodcastsToDownload(persisted)) {
                enqueueDownload(candidate.id)
            }
        }
        return parsed.source
    }

    suspend fun deleteFeed(source: FeedSourceEntity) = withContext(Dispatchers.IO) {
        val items = mediaDao.getBySource(source.id)
        for (item in items) {
            item.localFilePath?.let { path ->
                runCatching { File(path).delete() }
            }
        }
        feedDao.delete(source)
    }

    fun enqueueDownload(mediaId: String) {
        EpisodeDownloadWorker.enqueue(
            context = context,
            mediaId = mediaId,
            wifiOnly = preferences.wifiOnlyDownloads.value
        )
    }

    suspend fun deleteDownload(mediaItem: MediaItemEntity) = withContext(Dispatchers.IO) {
        mediaItem.localFilePath?.let { path ->
            runCatching { File(path).delete() }
        }
        transcriptChunkDao.deleteForMedia(mediaItem.id)
        mediaDao.updateDownloadState(
            id = mediaItem.id,
            status = MediaItemEntity.DOWNLOAD_NONE,
            localFilePath = null
        )
    }

    suspend fun markPlayed(
        mediaId: String,
        isPlayed: Boolean,
        activePlayingMediaId: String? = null
    ) = withContext(Dispatchers.IO) {
        mediaDao.updatePlayedStatus(mediaId, isPlayed)
        if (isPlayed && preferences.autoDeleteFinishedDownloads.value && mediaId != activePlayingMediaId) {
            val item = mediaDao.getById(mediaId)
            if (item != null && item.downloadStatus == MediaItemEntity.DOWNLOAD_DOWNLOADED) {
                deleteDownload(item)
            }
        }
    }

    suspend fun cleanupFinishedDownloadIfNeeded(mediaId: String) = withContext(Dispatchers.IO) {
        if (!preferences.autoDeleteFinishedDownloads.value) return@withContext
        val item = mediaDao.getById(mediaId) ?: return@withContext
        if (item.isPlayed && item.downloadStatus == MediaItemEntity.DOWNLOAD_DOWNLOADED) {
            deleteDownload(item)
        }
    }

    suspend fun enforceRetentionLimitForSource(
        sourceId: String,
        activePlayingMediaId: String? = null
    ): Int = withContext(Dispatchers.IO) {
        val maxKept = preferences.maxKeptDownloadsPerFeed.value
        if (maxKept <= 0) return@withContext 0
        val downloaded = mediaDao.getDownloadedBySource(sourceId)
        val toPrune = StorageRetentionPolicy.selectDownloadsToPrune(
            downloadedForSource = downloaded,
            maxKeptPerFeed = maxKept,
            activePlayingMediaId = activePlayingMediaId
        )
        for (item in toPrune) {
            deleteDownload(item)
        }
        toPrune.size
    }

    suspend fun enforceRetentionAcrossAllPodcasts(activePlayingMediaId: String? = null): Int =
        withContext(Dispatchers.IO) {
            var pruned = 0
            for (source in feedDao.getByType(FeedSourceEntity.TYPE_PODCAST_RSS)) {
                pruned += enforceRetentionLimitForSource(source.id, activePlayingMediaId)
            }
            pruned
        }

    suspend fun enqueuePendingTranscriptions(): Int = withContext(Dispatchers.IO) {
        val pending = mediaDao.getDownloadedPendingTranscription()
        var queued = 0
        for (item in pending) {
            val file = item.localFilePath?.let { File(it) }
            if (file != null && file.exists()) {
                TranscriptionWorker.enqueue(context, item.id)
                queued++
            }
        }
        queued
    }

    fun retryTranscription(mediaId: String) {
        TranscriptionWorker.enqueue(context, mediaId)
    }

    suspend fun pinPlayNext(mediaId: String) = withContext(Dispatchers.IO) {
        val currentMin = mediaDao.getMinQueueOrder() ?: 0L
        mediaDao.updateQueueOrder(mediaId, minOf(0L, currentMin) - 1L)
    }

    suspend fun setCustomQueueOrder(orderedIds: List<String>) = withContext(Dispatchers.IO) {
        orderedIds.forEachIndexed { index, id ->
            mediaDao.updateQueueOrder(id, (index + 1).toLong())
        }
    }

    suspend fun removeMediaItem(item: MediaItemEntity) = withContext(Dispatchers.IO) {
        item.localFilePath?.let { path ->
            runCatching { File(path).delete() }
        }
        mediaDao.deleteById(item.id)
    }

    suspend fun saveAiInsights(mediaId: String, insightsJson: String) = withContext(Dispatchers.IO) {
        mediaDao.updateAiSummaryJson(mediaId, insightsJson)
    }

    suspend fun syncSponsorBlockForVideo(videoId: String): List<SkipSegmentEntity> {
        val categories = preferences.sponsorBlockCategories.value
        val segments = sponsorBlockApi.fetchSkipSegments(videoId, categories)
        skipSegmentDao.replaceSegmentsForSource(
            mediaItemId = videoId,
            source = SkipSegmentEntity.SOURCE_SPONSORBLOCK,
            segments = segments
        )
        return segments
    }

    fun buildPlaybackUri(item: MediaItemEntity): String {
        val localFile = item.localFilePath?.let { File(it) }
        if (localFile != null && localFile.exists()) {
            return localFile.toURI().toString()
        }
        return if (item.type == MediaItemEntity.TYPE_YOUTUBE) {
            YouTubeLazyUri.build(videoId = item.id, videoUrl = item.remoteUrl)
        } else {
            item.remoteUrl
        }
    }

    suspend fun resolvePlaybackUri(item: MediaItemEntity): String = withContext(Dispatchers.IO) {
        val localFile = item.localFilePath?.let { File(it) }
        if (localFile != null && localFile.exists()) {
            return@withContext localFile.toURI().toString()
        }
        if (item.type == MediaItemEntity.TYPE_YOUTUBE) {
            youTubeRepository.resolveAudioStreamUrlCached(item.id, item.remoteUrl)
        } else {
            item.remoteUrl
        }
    }

    suspend fun prewarmYouTubeStream(item: MediaItemEntity) = withContext(Dispatchers.IO) {
        if (item.type != MediaItemEntity.TYPE_YOUTUBE) return@withContext
        val localFile = item.localFilePath?.let { File(it) }
        if (localFile != null && localFile.exists()) return@withContext
        runCatching {
            youTubeRepository.resolveAudioStreamUrlCached(item.id, item.remoteUrl)
        }
    }

    suspend fun savePlaybackPosition(mediaId: String, positionMs: Long) {
        mediaDao.updateLastPosition(mediaId, positionMs.coerceAtLeast(0L))
    }

    suspend fun toggleSkipSegment(segmentId: Long, enabled: Boolean) {
        skipSegmentDao.setEnabled(segmentId, enabled)
    }
}
