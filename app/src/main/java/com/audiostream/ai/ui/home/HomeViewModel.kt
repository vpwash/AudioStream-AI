package com.audiostream.ai.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.audiostream.ai.ai.AiCoreAdClassifier
import com.audiostream.ai.ai.AiCoreStatus
import com.audiostream.ai.data.AudioStreamRepository
import com.audiostream.ai.data.local.AppDatabase
import com.audiostream.ai.data.local.AppPreferences
import com.audiostream.ai.data.local.DownloadDeletePolicy
import com.audiostream.ai.data.local.QueueSortOrder
import com.audiostream.ai.data.local.entity.FeedSourceEntity
import com.audiostream.ai.data.local.entity.MediaItemEntity
import com.audiostream.ai.data.local.entity.SkipSegmentEntity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class QueueFilter(val label: String) {
    ALL("All"),
    PODCASTS("Podcasts"),
    YOUTUBE("YouTube"),
    DOWNLOADED("Downloaded")
}

data class HomeUiState(
    val selectedFilter: QueueFilter = QueueFilter.ALL,
    val feeds: List<FeedSourceEntity> = emptyList(),
    val selectedSourceId: String? = null,
    val sortOrder: QueueSortOrder = QueueSortOrder.NEWEST_FIRST,
    val hidePlayed: Boolean = false,
    val items: List<MediaItemEntity> = emptyList(),
    val newestItemIds: Set<String> = emptySet(),
    val nowMs: Long = System.currentTimeMillis(),
    val pendingScanCount: Int = 0,
    val isScanningAds: Boolean = false,
    val scanStatusMessage: String? = null,
    val isRefreshing: Boolean = false,
    val aiCoreStatus: AiCoreStatus = AiCoreStatus.UNKNOWN,
    val generatingInsightsForId: String? = null
)

/**
 * Owns the foreground-only AiCoreAdClassifier lifecycle so Gemini Nano is only
 * invoked while the app is in the foreground, and closed cleanly in onCleared().
 */
class HomeViewModel(
    private val database: AppDatabase,
    private val repository: AudioStreamRepository,
    private val preferences: AppPreferences
) : ViewModel() {

    private val aiCoreClassifier: AiCoreAdClassifier? = runCatching {
        AiCoreAdClassifier()
    }.getOrNull()

    private val selectedFilter = MutableStateFlow(QueueFilter.ALL)
    private val selectedSourceId = MutableStateFlow<String?>(null)
    private val isScanningAds = MutableStateFlow(false)
    private val scanStatusMessage = MutableStateFlow<String?>(null)
    private val isRefreshing = MutableStateFlow(false)
    private val aiCoreStatus = MutableStateFlow(AiCoreStatus.UNKNOWN)
    private val _generatingInsightsForId = MutableStateFlow<String?>(null)
    val generatingInsightsForId: StateFlow<String?> = _generatingInsightsForId.asStateFlow()

    private val nowMsFlow = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(60_000L)
        }
    }

    private val scanFlow = combine(
        isScanningAds,
        scanStatusMessage,
        isRefreshing,
        aiCoreStatus,
        _generatingInsightsForId
    ) { scanning, msg, refreshing, status, insightsId ->
        ScanBundle(scanning, msg, refreshing, status, insightsId)
    }

    private val viewOptionsFlow = combine(
        selectedFilter,
        selectedSourceId,
        repository.observeFeeds(),
        preferences.queueSortOrder,
        preferences.hidePlayedItems
    ) { filter, sourceId, feeds, sortOrder, hidePlayed ->
        ViewOptionsBundle(filter, sourceId, feeds, sortOrder, hidePlayed)
    }

    val uiState: StateFlow<HomeUiState> = combine(
        repository.observeMediaItems(),
        repository.observePendingAdScan(),
        viewOptionsFlow,
        scanFlow,
        nowMsFlow
    ) { allItems, pendingScan, options, bundle, nowMs ->
        val validSelectedSourceId = options.selectedSourceId?.takeIf { id ->
            options.feeds.any { it.id == id }
        }
        val ordered = QueueOrganizer.buildQueueView(
            allItems = allItems,
            filter = options.filter,
            selectedSourceId = validSelectedSourceId,
            sortOrder = options.sortOrder,
            hidePlayed = options.hidePlayed
        )
        val newestItemIds = QueueMetadataFormatter.findNewestItemIdsBySource(allItems)
        HomeUiState(
            selectedFilter = options.filter,
            feeds = options.feeds,
            selectedSourceId = validSelectedSourceId,
            sortOrder = options.sortOrder,
            hidePlayed = options.hidePlayed,
            items = ordered,
            newestItemIds = newestItemIds,
            nowMs = nowMs,
            pendingScanCount = pendingScan.size,
            isScanningAds = bundle.scanning,
            scanStatusMessage = bundle.message,
            isRefreshing = bundle.refreshing,
            aiCoreStatus = bundle.status,
            generatingInsightsForId = bundle.generatingInsightsForId
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState()
    )

    private var lastAutoRefreshAtMs: Long = 0L

    init {
        checkAiCoreStatus()
    }

    fun onAppForegrounded() {
        checkAiCoreStatus()
        val now = System.currentTimeMillis()
        if (!isRefreshing.value && (now - lastAutoRefreshAtMs) >= AUTO_REFRESH_INTERVAL_MS) {
            lastAutoRefreshAtMs = now
            refreshFeeds()
        }
        if (!preferences.autoScanAdsOnForeground.value || isScanningAds.value) return
        viewModelScope.launch {
            val pending = database.mediaDao().getPendingAdScan()
            if (pending.isNotEmpty()) {
                processPendingAdScans()
            }
        }
    }

    fun selectFilter(filter: QueueFilter) {
        selectedFilter.value = filter
    }

    fun selectSource(sourceId: String?) {
        selectedSourceId.value = if (sourceId != null && selectedSourceId.value == sourceId) {
            null
        } else {
            sourceId
        }
    }

    fun toggleHidePlayed() {
        preferences.setHidePlayedItems(!preferences.hidePlayedItems.value)
    }

    fun cycleSortOrder() {
        val entries = QueueSortOrder.entries
        val nextIndex = (entries.indexOf(preferences.queueSortOrder.value) + 1) % entries.size
        preferences.setQueueSortOrder(entries[nextIndex])
    }

    fun refreshFeeds() {
        if (isRefreshing.value) return
        viewModelScope.launch {
            isRefreshing.value = true
            lastAutoRefreshAtMs = System.currentTimeMillis()
            val currentSource = uiState.value.selectedSourceId
            if (currentSource != null) {
                runCatching { repository.refreshFeedById(currentSource) }
            } else {
                runCatching { repository.refreshAllFeeds() }
            }
            isRefreshing.value = false
        }
    }

    fun downloadEpisode(item: MediaItemEntity) {
        repository.enqueueDownload(item.id)
    }

    fun deleteDownload(item: MediaItemEntity) {
        viewModelScope.launch {
            repository.deleteDownload(item)
        }
    }

    fun updateChannelSettings(
        sourceId: String,
        playbackSpeed: Float?,
        introSkipSec: Int,
        outroSkipSec: Int,
        autoDownloadEnabled: Boolean,
        autoDownloadCount: Int,
        deletePolicy: DownloadDeletePolicy
    ) {
        viewModelScope.launch {
            repository.updateShowDefaults(
                sourceId = sourceId,
                playbackSpeed = playbackSpeed,
                introSkipSec = introSkipSec,
                outroSkipSec = outroSkipSec,
                autoDownloadEnabled = autoDownloadEnabled,
                autoDownloadCount = autoDownloadCount,
                deletePolicy = deletePolicy
            )
            scanStatusMessage.value = if (autoDownloadEnabled) {
                "Auto-download enabled ($autoDownloadCount latest, delete: ${deletePolicy.label})"
            } else {
                "Updated channel settings"
            }
        }
    }

    fun setChannelPreferVideo(sourceId: String, preferVideo: Boolean) {
        viewModelScope.launch {
            repository.setChannelPreferVideo(sourceId, preferVideo)
        }
    }

    fun markPlayed(item: MediaItemEntity, played: Boolean, activePlayingMediaId: String?) {
        viewModelScope.launch {
            repository.markPlayed(item.id, played, activePlayingMediaId = activePlayingMediaId)
        }
    }

    fun pinPlayNext(item: MediaItemEntity) {
        viewModelScope.launch {
            repository.pinPlayNext(item.id)
        }
    }

    fun moveItem(item: MediaItemEntity, moveUp: Boolean) {
        viewModelScope.launch {
            val currentList = uiState.value.items.toMutableList()
            val index = currentList.indexOfFirst { it.id == item.id }
            if (index < 0) return@launch
            val targetIndex = if (moveUp) index - 1 else index + 1
            if (targetIndex !in currentList.indices) return@launch
            val swapped = currentList[targetIndex]
            currentList[targetIndex] = item
            currentList[index] = swapped
            preferences.setQueueSortOrder(QueueSortOrder.CUSTOM)
            repository.setCustomQueueOrder(currentList.map { it.id })
        }
    }

    fun removeItem(item: MediaItemEntity) {
        viewModelScope.launch {
            repository.removeMediaItem(item)
        }
    }

    fun retryTranscription(item: MediaItemEntity) {
        repository.retryTranscription(item.id)
        scanStatusMessage.value = "Queued transcription for ${item.title.take(28)}"
    }

    fun rescanAdsForEpisode(item: MediaItemEntity) {
        viewModelScope.launch {
            database.mediaDao().updateAdScanStatus(item.id, MediaItemEntity.AD_SCAN_PENDING)
            processPendingAdScans()
        }
    }

    fun checkAiCoreStatus() {
        val classifier = aiCoreClassifier ?: run {
            aiCoreStatus.value = AiCoreStatus.UNAVAILABLE
            return
        }
        viewModelScope.launch {
            aiCoreStatus.value = classifier.refreshStatus()
        }
    }

    fun generateInsightsForEpisode(mediaId: String) {
        if (_generatingInsightsForId.value != null) return
        val classifier = aiCoreClassifier ?: run {
            scanStatusMessage.value = "AICore Gemini Nano unavailable on this device"
            return
        }

        viewModelScope.launch {
            _generatingInsightsForId.value = mediaId
            try {
                var status = classifier.refreshStatus()
                aiCoreStatus.value = status
                if (status == AiCoreStatus.DOWNLOADABLE) {
                    status = classifier.downloadModelIfNeeded()
                    aiCoreStatus.value = status
                }
                if (status != AiCoreStatus.AVAILABLE) {
                    scanStatusMessage.value = "AICore unavailable ($status) for summary generation"
                    return@launch
                }
                val chunks = database.transcriptChunkDao().getForMedia(mediaId)
                if (chunks.isEmpty()) {
                    scanStatusMessage.value = "Download & transcribe this episode first to generate summary"
                    return@launch
                }
                val insights = classifier.generateEpisodeInsights(chunks)
                repository.saveAiInsights(mediaId, insights.toJson())
            } catch (e: Exception) {
                scanStatusMessage.value = "Summary error: ${e.message}"
            } finally {
                _generatingInsightsForId.value = null
            }
        }
    }

    fun processPendingAdScans() {
        if (isScanningAds.value) return
        val classifier = aiCoreClassifier ?: run {
            scanStatusMessage.value = "AICore Gemini Nano unavailable on this device"
            return
        }

        viewModelScope.launch {
            isScanningAds.value = true
            scanStatusMessage.value = "Checking Gemini Nano availability..."
            try {
                var status = classifier.refreshStatus()
                aiCoreStatus.value = status
                if (status == AiCoreStatus.DOWNLOADABLE) {
                    scanStatusMessage.value = "Downloading Gemini Nano..."
                    status = classifier.downloadModelIfNeeded()
                    aiCoreStatus.value = status
                }
                if (status != AiCoreStatus.AVAILABLE) {
                    scanStatusMessage.value = "AICore unavailable ($status). SponsorBlock remains active."
                    return@launch
                }

                val pending = database.mediaDao().getPendingAdScan()
                pending.forEachIndexed { epIdx, episode ->
                    val chunks = database.transcriptChunkDao().getForMedia(episode.id)
                    if (chunks.isEmpty()) {
                        database.mediaDao().updateAdScanStatus(episode.id, MediaItemEntity.AD_SCAN_SCANNED)
                        return@forEachIndexed
                    }
                    scanStatusMessage.value =
                        "Scanning ${epIdx + 1}/${pending.size}: ${episode.title.take(28)}"
                    val segments = classifier.classifyEpisode(
                        mediaItemId = episode.id,
                        chunks = chunks,
                        onChunkProgress = { done, total ->
                            scanStatusMessage.value =
                                "Scanning ${epIdx + 1}/${pending.size} (chunk $done/$total)"
                        }
                    )
                    database.skipSegmentDao().replaceSegmentsForSource(
                        mediaItemId = episode.id,
                        source = SkipSegmentEntity.SOURCE_AICORE_AD,
                        segments = segments
                    )
                    database.mediaDao().updateAdScanStatus(episode.id, MediaItemEntity.AD_SCAN_SCANNED)
                }
                scanStatusMessage.value = "Ad scanning complete"
            } catch (e: Exception) {
                scanStatusMessage.value = "Scan error: ${e.message}"
            } finally {
                isScanningAds.value = false
            }
        }
    }

    fun dismissScanMessage() {
        scanStatusMessage.value = null
    }

    override fun onCleared() {
        aiCoreClassifier?.close()
        super.onCleared()
    }

    private data class ViewOptionsBundle(
        val filter: QueueFilter,
        val selectedSourceId: String?,
        val feeds: List<FeedSourceEntity>,
        val sortOrder: QueueSortOrder,
        val hidePlayed: Boolean
    )

    private data class ScanBundle(
        val scanning: Boolean,
        val message: String?,
        val refreshing: Boolean,
        val status: AiCoreStatus,
        val generatingInsightsForId: String?
    )

    companion object {
        private const val AUTO_REFRESH_INTERVAL_MS = 15L * 60L * 1000L
    }
}
