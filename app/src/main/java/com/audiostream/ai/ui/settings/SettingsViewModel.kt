package com.audiostream.ai.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.audiostream.ai.ai.AiCoreAdClassifier
import com.audiostream.ai.ai.AiCoreStatus
import com.audiostream.ai.ai.WhisperModelDownloadState
import com.audiostream.ai.ai.WhisperModelManager
import com.audiostream.ai.data.AudioStreamRepository
import com.audiostream.ai.data.local.AppPreferences
import com.audiostream.ai.data.local.WhisperModelType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val aiCoreStatus: AiCoreStatus = AiCoreStatus.UNKNOWN,
    val aiCoreDownloadProgress: Float = 0f,
    val wifiOnlyDownloads: Boolean = true,
    val autoDownloadNewestPodcasts: Boolean = false,
    val autoDeleteFinishedDownloads: Boolean = false,
    val maxKeptDownloadsPerFeed: Int = 0,
    val autoScanAdsOnForeground: Boolean = false,
    val autoSkipGlobalEnabled: Boolean = true,
    val skipSilenceEnabled: Boolean = false,
    val voiceBoostEnabled: Boolean = false,
    val seekBackSec: Int = 15,
    val seekForwardSec: Int = 30,
    val selectedWhisperModel: WhisperModelType = WhisperModelType.TINY_EN,
    val whisperStates: Map<WhisperModelType, WhisperModelDownloadState> = emptyMap(),
    val sponsorBlockCategories: Set<String> = AppPreferences.DEFAULT_CATEGORIES,
    val statusMessage: String? = null
)

class SettingsViewModel(
    private val preferences: AppPreferences,
    private val whisperModelManager: WhisperModelManager,
    private val repository: AudioStreamRepository
) : ViewModel() {

    private val aiCoreClassifier: AiCoreAdClassifier? = runCatching {
        AiCoreAdClassifier()
    }.getOrNull()

    private val aiCoreStatus = MutableStateFlow(AiCoreStatus.UNKNOWN)
    private val aiCoreDownloadProgress = MutableStateFlow(0f)
    private val statusMessage = MutableStateFlow<String?>(null)

    private val downloadPrefsFlow = combine(
        preferences.wifiOnlyDownloads,
        preferences.autoDownloadNewestPodcasts,
        preferences.autoDeleteFinishedDownloads,
        preferences.maxKeptDownloadsPerFeed,
        preferences.autoScanAdsOnForeground
    ) { wifi, autoDownload, autoDelete, maxKept, autoScan ->
        DownloadPrefBundle(wifi, autoDownload, autoDelete, maxKept, autoScan)
    }

    private val playbackPrefsFlow = combine(
        preferences.autoSkipGlobalEnabled,
        preferences.skipSilenceEnabled,
        preferences.voiceBoostEnabled,
        preferences.seekBackSec,
        preferences.seekForwardSec
    ) { autoSkip, skipSilence, voiceBoost, backSec, fwdSec ->
        PlaybackPrefBundle(autoSkip, skipSilence, voiceBoost, backSec, fwdSec)
    }

    private val modelPrefsFlow = combine(
        preferences.selectedWhisperModel,
        preferences.sponsorBlockCategories,
        whisperModelManager.states,
        statusMessage
    ) { selectedModel, categories, whisperStates, msg ->
        ModelBundle(selectedModel, categories, whisperStates, msg)
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        combine(aiCoreStatus, aiCoreDownloadProgress) { status, progress -> status to progress },
        downloadPrefsFlow,
        playbackPrefsFlow,
        modelPrefsFlow
    ) { (status, progress), dl, pb, mdl ->
        SettingsUiState(
            aiCoreStatus = status,
            aiCoreDownloadProgress = progress,
            wifiOnlyDownloads = dl.wifiOnly,
            autoDownloadNewestPodcasts = dl.autoDownloadNewestPodcasts,
            autoDeleteFinishedDownloads = dl.autoDeleteFinished,
            maxKeptDownloadsPerFeed = dl.maxKeptDownloads,
            autoScanAdsOnForeground = dl.autoScanForeground,
            autoSkipGlobalEnabled = pb.autoSkip,
            skipSilenceEnabled = pb.skipSilence,
            voiceBoostEnabled = pb.voiceBoost,
            seekBackSec = pb.seekBackSec,
            seekForwardSec = pb.seekForwardSec,
            selectedWhisperModel = mdl.selectedModel,
            whisperStates = mdl.whisperStates,
            sponsorBlockCategories = mdl.categories,
            statusMessage = mdl.statusMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState()
    )

    init {
        refreshAiCoreStatus()
    }

    fun refreshAiCoreStatus() {
        val classifier = aiCoreClassifier ?: run {
            aiCoreStatus.value = AiCoreStatus.UNAVAILABLE
            return
        }
        viewModelScope.launch {
            aiCoreStatus.value = classifier.refreshStatus()
        }
    }

    fun downloadAiCoreModel() {
        val classifier = aiCoreClassifier ?: return
        viewModelScope.launch {
            val progressJob = launch {
                classifier.downloadProgress.collect { aiCoreDownloadProgress.value = it }
            }
            val statusJob = launch {
                classifier.status.collect { aiCoreStatus.value = it }
            }
            classifier.downloadModelIfNeeded()
            progressJob.cancel()
            statusJob.cancel()
        }
    }

    fun setWifiOnlyDownloads(enabled: Boolean) {
        preferences.setWifiOnlyDownloads(enabled)
        repository.syncAutoDownloadSchedule()
    }

    fun setAutoDownloadNewestPodcasts(enabled: Boolean) {
        preferences.setAutoDownloadNewestPodcasts(enabled)
        repository.syncAutoDownloadSchedule()
        if (enabled) {
            viewModelScope.launch {
                repository.enqueueAutoDownloadsForNewestPodcasts()
            }
        }
    }

    fun setAutoDeleteFinishedDownloads(enabled: Boolean) {
        preferences.setAutoDeleteFinishedDownloads(enabled)
    }

    fun setMaxKeptDownloadsPerFeed(count: Int) {
        preferences.setMaxKeptDownloadsPerFeed(count)
        if (count > 0) {
            viewModelScope.launch {
                val pruned = repository.enforceRetentionAcrossAllPodcasts()
                if (pruned > 0) {
                    statusMessage.value = "Cleaned up $pruned old download${if (pruned == 1) "" else "s"}"
                }
            }
        }
    }

    fun setAutoScanAdsOnForeground(enabled: Boolean) {
        preferences.setAutoScanAdsOnForeground(enabled)
    }

    fun setAutoSkipGlobalEnabled(enabled: Boolean) {
        preferences.setAutoSkipGlobalEnabled(enabled)
    }

    fun setSkipSilenceEnabled(enabled: Boolean) {
        preferences.setSkipSilenceEnabled(enabled)
    }

    fun setVoiceBoostEnabled(enabled: Boolean) {
        preferences.setVoiceBoostEnabled(enabled)
    }

    fun setSeekBackSec(seconds: Int) {
        preferences.setSeekBackSec(seconds)
    }

    fun setSeekForwardSec(seconds: Int) {
        preferences.setSeekForwardSec(seconds)
    }

    fun selectWhisperModel(model: WhisperModelType) {
        preferences.setSelectedWhisperModel(model)
    }

    fun downloadWhisperModel(model: WhisperModelType) {
        viewModelScope.launch {
            val result = whisperModelManager.downloadModel(model)
            if (result.isSuccess) {
                preferences.setSelectedWhisperModel(model)
                val queued = repository.enqueuePendingTranscriptions()
                if (queued > 0) {
                    statusMessage.value = "Queued Whisper transcription for $queued pending download${if (queued == 1) "" else "s"}"
                }
            }
        }
    }

    fun transcribePendingDownloads() {
        viewModelScope.launch {
            val queued = repository.enqueuePendingTranscriptions()
            statusMessage.value = if (queued > 0) {
                "Queued transcription for $queued episode${if (queued == 1) "" else "s"}"
            } else {
                "No pending downloaded episodes found"
            }
        }
    }

    fun deleteWhisperModel(model: WhisperModelType) {
        whisperModelManager.deleteModel(model)
    }

    fun toggleSponsorBlockCategory(category: String, enabled: Boolean) {
        preferences.toggleSponsorBlockCategory(category, enabled)
    }

    override fun onCleared() {
        aiCoreClassifier?.close()
        super.onCleared()
    }

    private data class DownloadPrefBundle(
        val wifiOnly: Boolean,
        val autoDownloadNewestPodcasts: Boolean,
        val autoDeleteFinished: Boolean,
        val maxKeptDownloads: Int,
        val autoScanForeground: Boolean
    )

    private data class PlaybackPrefBundle(
        val autoSkip: Boolean,
        val skipSilence: Boolean,
        val voiceBoost: Boolean,
        val seekBackSec: Int,
        val seekForwardSec: Int
    )

    private data class ModelBundle(
        val selectedModel: WhisperModelType,
        val categories: Set<String>,
        val whisperStates: Map<WhisperModelType, WhisperModelDownloadState>,
        val statusMessage: String?
    )
}
