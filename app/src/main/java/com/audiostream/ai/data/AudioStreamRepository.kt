package com.audiostream.ai.data

import android.content.Context
import com.audiostream.ai.data.local.AppDatabase
import com.audiostream.ai.data.local.AppPreferences
import com.audiostream.ai.data.local.DownloadDeletePolicy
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
    fun observeFeedSource(sourceId: String): Flow<FeedSourceEntity?> = feedDao.observeById(sourceId)

    suspend fun setChannelPreferVideo(sourceId: String, preferVideo: Boolean) = withContext(Dispatchers.IO) {
        feedDao.updatePreferVideo(sourceId, preferVideo)
    }

    suspend fun updateShowDefaults(
        sourceId: String,
        playbackSpeed: Float?,
        introSkipSec: Int,
        outroSkipSec: Int,
        autoDownloadEnabled: Boolean,
        autoDownloadCount: Int,
        deletePolicy: DownloadDeletePolicy
    ) = withContext(Dispatchers.IO) {
        val clampedCount = autoDownloadCount.coerceIn(1, 50)
        feedDao.updateShowDefaults(
            id = sourceId,
            playbackSpeed = playbackSpeed?.coerceIn(0.75f, 2.5f),
            introSkipSec = introSkipSec.coerceIn(0, 600),
            outroSkipSec = outroSkipSec.coerceIn(0, 600),
            autoDownloadEnabled = autoDownloadEnabled,
            autoDownloadCount = clampedCount,
            deletePolicy = deletePolicy.id
        )
        syncAutoDownloadSchedule()
        if (autoDownloadEnabled) {
            enqueueAutoDownloadsForSource(sourceId)
        }
        enforceDeletionPolicyForSource(sourceId)
    }

    private suspend fun upsertSourcePreservingSettings(source: FeedSourceEntity) {
        val insertedId = feedDao.insertIgnore(source)
        if (insertedId == -1L) {
            feedDao.updateMetadata(
                id = source.id,
                title = source.title,
                url = source.url,
                artworkUrl = source.artworkUrl,
                lastSyncedAt = source.lastSyncedAt
            )
        }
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
                upsertSourcePreservingSettings(parsed.source)
                mediaDao.insertAllIgnore(parsed.items)
                enqueueAutoDownloadsForSource(parsed.source.id)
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
                val parsed = youTubeRepository.refreshSource(source)
                upsertSourcePreservingSettings(
                    parsed.source.copy(
                        id = source.id,
                        artworkUrl = source.artworkUrl ?: parsed.source.artworkUrl,
                        lastSyncedAt = System.currentTimeMillis()
                    )
                )
                mediaDao.insertAllIgnore(parsed.items.map { it.copy(sourceId = source.id) })
                parsed.items.forEach { item ->
                    if (!item.description.isNullOrBlank()) {
                        mediaDao.updateDescription(item.id, item.description)
                    }
                }
                enqueueAutoDownloadsForSource(source.id)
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
                    val parsed = youTubeRepository.refreshSource(source)
                    upsertSourcePreservingSettings(
                        parsed.source.copy(
                            id = source.id,
                            artworkUrl = source.artworkUrl ?: parsed.source.artworkUrl,
                            lastSyncedAt = System.currentTimeMillis()
                        )
                    )
                    mediaDao.insertAllIgnore(parsed.items.map { it.copy(sourceId = source.id) })
                    parsed.items.forEach { item ->
                        if (!item.description.isNullOrBlank()) {
                            mediaDao.updateDescription(item.id, item.description)
                        }
                    }
                    enqueueAutoDownloadsForSource(source.id)
                    refreshed++
                }
            } catch (e: Exception) {
                android.util.Log.w("AudioStreamRepository", "Failed refreshing feed ${source.title}: ${e.message}")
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

    suspend fun refreshAutoDownloadEnabledFeeds(): Int = withContext(Dispatchers.IO) {
        var refreshed = 0
        val globalPodcastAutoDownload = preferences.autoDownloadNewestPodcasts.value
        val sources = feedDao.getAll()
        for (source in sources) {
            val shouldSync = source.autoDownloadEnabled ||
                (globalPodcastAutoDownload && source.type == FeedSourceEntity.TYPE_PODCAST_RSS)
            if (!shouldSync || source.id == YouTubeRepository.SINGLE_VIDEOS_SOURCE_ID) continue
            try {
                if (source.type == FeedSourceEntity.TYPE_PODCAST_RSS) {
                    addOrRefreshRss(source.url, existingSourceId = source.id)
                } else {
                    val parsed = youTubeRepository.refreshSource(source)
                    upsertSourcePreservingSettings(
                        parsed.source.copy(
                            id = source.id,
                            artworkUrl = source.artworkUrl ?: parsed.source.artworkUrl,
                            lastSyncedAt = System.currentTimeMillis()
                        )
                    )
                    mediaDao.insertAllIgnore(parsed.items.map { it.copy(sourceId = source.id) })
                    enqueueAutoDownloadsForSource(source.id)
                }
                refreshed++
            } catch (e: Exception) {
                android.util.Log.w("AudioStreamRepository", "Failed background sync for ${source.title}: ${e.message}")
            }
        }
        enforceAllDeletionPolicies()
        refreshed
    }

    suspend fun enqueueAutoDownloadsForSource(sourceId: String): Int = withContext(Dispatchers.IO) {
        val source = feedDao.getById(sourceId) ?: return@withContext 0
        val items = mediaDao.getBySource(sourceId)
        val candidates = AutoDownloadPolicy.selectEpisodesToDownloadForSource(
            source = source,
            items = items,
            globalAutoDownloadPodcasts = preferences.autoDownloadNewestPodcasts.value,
            globalDefaultCount = preferences.defaultAutoDownloadCount.value
        )
        for (candidate in candidates) {
            enqueueDownload(candidate.id)
        }
        candidates.size
    }

    suspend fun enqueueAutoDownloadsForNewestPodcasts(): Int = withContext(Dispatchers.IO) {
        var total = 0
        for (source in feedDao.getAll()) {
            total += enqueueAutoDownloadsForSource(source.id)
        }
        total
    }

    suspend fun syncAutoDownloadSchedule() = withContext(Dispatchers.IO) {
        val anyChannelAutoDownload = feedDao.countAutoDownloadEnabled() > 0
        val globalDeletePolicy = preferences.defaultDeletePolicy.value
        val hasAgeDeletePolicy = isAgeBasedDeletePolicy(globalDeletePolicy) ||
            feedDao.getAll().any { isAgeBasedDeletePolicy(DownloadDeletePolicy.fromId(it.deletePolicy)) }
        val shouldSchedule = preferences.autoDownloadNewestPodcasts.value ||
            anyChannelAutoDownload ||
            hasAgeDeletePolicy

        PodcastSyncWorker.syncSchedule(
            context = context,
            enabled = shouldSchedule,
            wifiOnly = preferences.wifiOnlyDownloads.value
        )
    }

    private fun isAgeBasedDeletePolicy(policy: DownloadDeletePolicy): Boolean {
        return policy == DownloadDeletePolicy.AFTER_24_HOURS ||
            policy == DownloadDeletePolicy.AFTER_7_DAYS ||
            policy == DownloadDeletePolicy.AFTER_30_DAYS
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
        upsertSourcePreservingSettings(parsed.source)
        mediaDao.insertAllIgnore(parsed.episodes)
        for (episode in parsed.episodes) {
            if (!episode.transcriptUrl.isNullOrBlank()) {
                mediaDao.updateTranscriptMetadata(
                    id = episode.id,
                    url = episode.transcriptUrl,
                    mimeType = episode.transcriptMimeType
                )
            }
            if (!episode.description.isNullOrBlank()) {
                mediaDao.updateDescription(episode.id, episode.description)
            }
        }
        enqueueAutoDownloadsForSource(parsed.source.id)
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
        if (isPlayed && mediaId != activePlayingMediaId) {
            cleanupFinishedDownloadIfNeeded(mediaId)
        }
    }

    suspend fun cleanupFinishedDownloadIfNeeded(mediaId: String) = withContext(Dispatchers.IO) {
        val item = mediaDao.getById(mediaId) ?: return@withContext
        if (!item.isPlayed || item.downloadStatus != MediaItemEntity.DOWNLOAD_DOWNLOADED) return@withContext
        val source = feedDao.getById(item.sourceId) ?: return@withContext
        val effectivePolicy = StorageRetentionPolicy.resolveEffectiveDeletePolicy(
            channelPolicyId = source.deletePolicy,
            globalPolicy = preferences.defaultDeletePolicy.value
        )
        if (effectivePolicy == DownloadDeletePolicy.AFTER_PLAYED) {
            deleteDownload(item)
        }
    }

    suspend fun enforceDeletionPolicyForSource(
        sourceId: String,
        activePlayingMediaId: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): Int = withContext(Dispatchers.IO) {
        val source = feedDao.getById(sourceId) ?: return@withContext 0
        val downloaded = mediaDao.getDownloadedBySource(sourceId)
        val toDelete = StorageRetentionPolicy.selectDownloadsToDeleteForSource(
            source = source,
            downloadedItems = downloaded,
            globalPolicy = preferences.defaultDeletePolicy.value,
            globalMaxKeptPerFeed = preferences.maxKeptDownloadsPerFeed.value,
            nowMs = nowMs,
            activePlayingMediaId = activePlayingMediaId
        )
        for (item in toDelete) {
            deleteDownload(item)
        }
        toDelete.size
    }

    suspend fun enforceAllDeletionPolicies(
        activePlayingMediaId: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): Int = withContext(Dispatchers.IO) {
        var deleted = 0
        for (source in feedDao.getAll()) {
            deleted += enforceDeletionPolicyForSource(source.id, activePlayingMediaId, nowMs)
        }
        deleted
    }

    suspend fun enforceRetentionLimitForSource(
        sourceId: String,
        activePlayingMediaId: String? = null
    ): Int = enforceDeletionPolicyForSource(sourceId, activePlayingMediaId)

    suspend fun enforceRetentionAcrossAllPodcasts(activePlayingMediaId: String? = null): Int =
        enforceAllDeletionPolicies(activePlayingMediaId)

    suspend fun enqueuePendingTranscriptions(): Int = withContext(Dispatchers.IO) {
        val pending = mediaDao.getDownloadedPendingTranscription()
        var queued = 0
        for (item in pending) {
            val hasRssTranscript = !item.transcriptUrl.isNullOrBlank()
            val file = item.localFilePath?.let { File(it) }
            if (hasRssTranscript || (file != null && file.exists())) {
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

    fun buildPlaybackUri(item: MediaItemEntity, preferVideo: Boolean = false): String {
        if (item.type == MediaItemEntity.TYPE_YOUTUBE && preferVideo) {
            return YouTubeLazyUri.build(
                videoId = item.id,
                videoUrl = item.remoteUrl,
                preferVideo = true
            )
        }
        val localFile = item.localFilePath?.let { File(it) }
        if (localFile != null && localFile.exists()) {
            return localFile.toURI().toString()
        }
        return if (item.type == MediaItemEntity.TYPE_YOUTUBE) {
            YouTubeLazyUri.build(videoId = item.id, videoUrl = item.remoteUrl, preferVideo = false)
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
