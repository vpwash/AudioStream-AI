package com.audiostream.ai.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.audiostream.ai.ai.AiCoreAdClassifier
import com.audiostream.ai.ai.AiCoreStatus
import com.audiostream.ai.ai.WhisperModelDownloadState
import com.audiostream.ai.ai.WhisperModelManager
import com.audiostream.ai.data.AudioStreamRepository
import com.audiostream.ai.data.local.AppPreferences
import com.audiostream.ai.data.local.DownloadDeletePolicy
import com.audiostream.ai.data.local.WhisperModelType
import com.audiostream.ai.data.remote.GitHubReleaseInfo
import com.audiostream.ai.data.update.AppUpdateManager
import com.audiostream.ai.data.update.AppUpdateState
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
    val defaultAutoDownloadCount: Int = 1,
    val defaultDeletePolicy: DownloadDeletePolicy = DownloadDeletePolicy.NEVER,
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
    val appVersionName: String = "",
    val updateState: AppUpdateState = AppUpdateState.Idle,
    val statusMessage: String? = null
)

class SettingsViewModel(
    private val preferences: AppPreferences,
    private val whisperModelManager: WhisperModelManager,
    private val repository: AudioStreamRepository,
    private val appUpdateManager: AppUpdateManager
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
        preferences.defaultAutoDownloadCount,
        preferences.defaultDeletePolicy,
        preferences.maxKeptDownloadsPerFeed
    ) { wifi, autoDownload, defaultCount, defaultDelete, maxKept ->
        DownloadPrefBundle(wifi, autoDownload, defaultCount, defaultDelete, maxKept)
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
        preferences.autoScanAdsOnForeground,
        whisperModelManager.states,
        statusMessage
    ) { selectedModel, categories, autoScan, whisperStates, msg ->
        ModelBundle(selectedModel, categories, autoScan, whisperStates, msg)
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        combine(aiCoreStatus, aiCoreDownloadProgress) { status, progress -> status to progress },
        downloadPrefsFlow,
        playbackPrefsFlow,
        modelPrefsFlow,
        appUpdateManager.state
    ) { (status, progress), dl, pb, mdl, updateState ->
        SettingsUiState(
            aiCoreStatus = status,
            aiCoreDownloadProgress = progress,
            wifiOnlyDownloads = dl.wifiOnly,
            autoDownloadNewestPodcasts = dl.autoDownloadNewestPodcasts,
            defaultAutoDownloadCount = dl.defaultAutoDownloadCount,
            defaultDeletePolicy = dl.defaultDeletePolicy,
            autoDeleteFinishedDownloads = dl.defaultDeletePolicy == DownloadDeletePolicy.AFTER_PLAYED,
            maxKeptDownloadsPerFeed = dl.maxKeptDownloads,
            autoScanAdsOnForeground = mdl.autoScanForeground,
            autoSkipGlobalEnabled = pb.autoSkip,
            skipSilenceEnabled = pb.skipSilence,
            voiceBoostEnabled = pb.voiceBoost,
            seekBackSec = pb.seekBackSec,
            seekForwardSec = pb.seekForwardSec,
            selectedWhisperModel = mdl.selectedModel,
            whisperStates = mdl.whisperStates,
            sponsorBlockCategories = mdl.categories,
            appVersionName = appUpdateManager.currentVersionName,
            updateState = updateState,
            statusMessage = mdl.statusMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState(appVersionName = appUpdateManager.currentVersionName)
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
        viewModelScope.launch { repository.syncAutoDownloadSchedule() }
    }

    fun setAutoDownloadNewestPodcasts(enabled: Boolean) {
        preferences.setAutoDownloadNewestPodcasts(enabled)
        viewModelScope.launch {
            repository.syncAutoDownloadSchedule()
            if (enabled) {
                repository.enqueueAutoDownloadsForNewestPodcasts()
            }
        }
    }

    fun setDefaultAutoDownloadCount(count: Int) {
        preferences.setDefaultAutoDownloadCount(count)
        if (preferences.autoDownloadNewestPodcasts.value) {
            viewModelScope.launch {
                repository.enqueueAutoDownloadsForNewestPodcasts()
            }
        }
    }

    fun setDefaultDeletePolicy(policy: DownloadDeletePolicy) {
        preferences.setDefaultDeletePolicy(policy)
        viewModelScope.launch {
            repository.syncAutoDownloadSchedule()
            val deleted = repository.enforceAllDeletionPolicies()
            if (deleted > 0) {
                statusMessage.value = "Cleaned up $deleted download${if (deleted == 1) "" else "s"}"
            }
        }
    }

    fun setAutoDeleteFinishedDownloads(enabled: Boolean) {
        preferences.setAutoDeleteFinishedDownloads(enabled)
        viewModelScope.launch {
            repository.syncAutoDownloadSchedule()
            if (enabled) {
                val deleted = repository.enforceAllDeletionPolicies()
                if (deleted > 0) {
                    statusMessage.value = "Cleaned up $deleted finished download${if (deleted == 1) "" else "s"}"
                }
            }
        }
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

    fun checkForUpdates() {
        viewModelScope.launch {
            appUpdateManager.checkForUpdates()
        }
    }

    fun downloadUpdate(release: GitHubReleaseInfo) {
        viewModelScope.launch {
            appUpdateManager.downloadUpdate(release)
        }
    }

    fun installDownloadedUpdate() {
        appUpdateManager.installDownloadedUpdate()
    }

    override fun onCleared() {
        aiCoreClassifier?.close()
        super.onCleared()
    }

    private data class DownloadPrefBundle(
        val wifiOnly: Boolean,
        val autoDownloadNewestPodcasts: Boolean,
        val defaultAutoDownloadCount: Int,
        val defaultDeletePolicy: DownloadDeletePolicy,
        val maxKeptDownloads: Int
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
        val autoScanForeground: Boolean,
        val whisperStates: Map<WhisperModelType, WhisperModelDownloadState>,
        val statusMessage: String?
    )
}
