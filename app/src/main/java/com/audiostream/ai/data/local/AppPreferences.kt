package com.audiostream.ai.data.local

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class WhisperModelType(
    val id: String,
    val displayName: String,
    val approxSizeLabel: String
) {
    TINY_EN("tiny.en", "Whisper tiny.en (INT8)", "~39 MB"),
    BASE_EN("base.en", "Whisper base.en (INT8)", "~142 MB");

    companion object {
        fun fromId(id: String?): WhisperModelType {
            return entries.firstOrNull { it.id == id } ?: TINY_EN
        }
    }
}

enum class QueueSortOrder(val id: String, val label: String) {
    NEWEST_FIRST("newest_first", "Newest"),
    UNPLAYED_FIRST("unplayed_first", "Unplayed"),
    SHORTEST_FIRST("shortest_first", "Shortest"),
    CUSTOM("custom", "Custom");

    companion object {
        fun fromId(id: String?): QueueSortOrder {
            return entries.firstOrNull { it.id == id } ?: NEWEST_FIRST
        }
    }
}

class AppPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("audiostream_prefs", Context.MODE_PRIVATE)

    private val _wifiOnlyDownloads = MutableStateFlow(prefs.getBoolean(KEY_WIFI_ONLY, true))
    val wifiOnlyDownloads: StateFlow<Boolean> = _wifiOnlyDownloads.asStateFlow()

    private val _autoDownloadNewestPodcasts =
        MutableStateFlow(prefs.getBoolean(KEY_AUTO_DOWNLOAD_NEWEST_PODCASTS, false))
    val autoDownloadNewestPodcasts: StateFlow<Boolean> = _autoDownloadNewestPodcasts.asStateFlow()

    private val _defaultAutoDownloadCount =
        MutableStateFlow(prefs.getInt(KEY_DEFAULT_AUTO_DOWNLOAD_COUNT, 1).coerceAtLeast(1))
    val defaultAutoDownloadCount: StateFlow<Int> = _defaultAutoDownloadCount.asStateFlow()

    private val _defaultDeletePolicy = MutableStateFlow(loadInitialDeletePolicy())
    val defaultDeletePolicy: StateFlow<DownloadDeletePolicy> = _defaultDeletePolicy.asStateFlow()

    private val _autoSkipGlobalEnabled = MutableStateFlow(prefs.getBoolean(KEY_AUTO_SKIP, true))
    val autoSkipGlobalEnabled: StateFlow<Boolean> = _autoSkipGlobalEnabled.asStateFlow()

    private val _selectedWhisperModel = MutableStateFlow(
        WhisperModelType.fromId(prefs.getString(KEY_WHISPER_MODEL, WhisperModelType.TINY_EN.id))
    )
    val selectedWhisperModel: StateFlow<WhisperModelType> = _selectedWhisperModel.asStateFlow()

    private val _sponsorBlockCategories = MutableStateFlow(
        prefs.getStringSet(KEY_SPONSORBLOCK_CATEGORIES, DEFAULT_CATEGORIES)?.toSet()
            ?: DEFAULT_CATEGORIES
    )
    val sponsorBlockCategories: StateFlow<Set<String>> = _sponsorBlockCategories.asStateFlow()

    private val _hidePlayedItems = MutableStateFlow(prefs.getBoolean(KEY_HIDE_PLAYED, false))
    val hidePlayedItems: StateFlow<Boolean> = _hidePlayedItems.asStateFlow()

    private val _autoDeleteFinishedDownloads =
        MutableStateFlow(prefs.getBoolean(KEY_AUTO_DELETE_FINISHED, false))
    val autoDeleteFinishedDownloads: StateFlow<Boolean> = _autoDeleteFinishedDownloads.asStateFlow()

    private val _maxKeptDownloadsPerFeed = MutableStateFlow(prefs.getInt(KEY_MAX_KEPT_DOWNLOADS, 0))
    val maxKeptDownloadsPerFeed: StateFlow<Int> = _maxKeptDownloadsPerFeed.asStateFlow()

    private val _autoScanAdsOnForeground =
        MutableStateFlow(prefs.getBoolean(KEY_AUTO_SCAN_FOREGROUND, false))
    val autoScanAdsOnForeground: StateFlow<Boolean> = _autoScanAdsOnForeground.asStateFlow()

    private val _skipSilenceEnabled = MutableStateFlow(prefs.getBoolean(KEY_SKIP_SILENCE, false))
    val skipSilenceEnabled: StateFlow<Boolean> = _skipSilenceEnabled.asStateFlow()

    private val _voiceBoostEnabled = MutableStateFlow(prefs.getBoolean(KEY_VOICE_BOOST, false))
    val voiceBoostEnabled: StateFlow<Boolean> = _voiceBoostEnabled.asStateFlow()

    private val _seekBackSec = MutableStateFlow(prefs.getInt(KEY_SEEK_BACK_SEC, 15))
    val seekBackSec: StateFlow<Int> = _seekBackSec.asStateFlow()

    private val _seekForwardSec = MutableStateFlow(prefs.getInt(KEY_SEEK_FORWARD_SEC, 30))
    val seekForwardSec: StateFlow<Int> = _seekForwardSec.asStateFlow()

    private val _queueSortOrder = MutableStateFlow(
        QueueSortOrder.fromId(prefs.getString(KEY_QUEUE_SORT_ORDER, QueueSortOrder.NEWEST_FIRST.id))
    )
    val queueSortOrder: StateFlow<QueueSortOrder> = _queueSortOrder.asStateFlow()

    fun setWifiOnlyDownloads(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WIFI_ONLY, enabled).apply()
        _wifiOnlyDownloads.value = enabled
    }

    private fun loadInitialDeletePolicy(): DownloadDeletePolicy {
        val stored = prefs.getString(KEY_DEFAULT_DELETE_POLICY, null)
        if (stored != null) {
            val parsed = DownloadDeletePolicy.fromId(stored)
            return if (parsed == DownloadDeletePolicy.USE_GLOBAL) DownloadDeletePolicy.NEVER else parsed
        }
        return if (prefs.getBoolean(KEY_AUTO_DELETE_FINISHED, false)) {
            DownloadDeletePolicy.AFTER_PLAYED
        } else {
            DownloadDeletePolicy.NEVER
        }
    }

    fun setAutoDownloadNewestPodcasts(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_DOWNLOAD_NEWEST_PODCASTS, enabled).apply()
        _autoDownloadNewestPodcasts.value = enabled
    }

    fun setDefaultAutoDownloadCount(count: Int) {
        val sanitized = count.coerceIn(1, 50)
        prefs.edit().putInt(KEY_DEFAULT_AUTO_DOWNLOAD_COUNT, sanitized).apply()
        _defaultAutoDownloadCount.value = sanitized
    }

    fun setDefaultDeletePolicy(policy: DownloadDeletePolicy) {
        val effective = if (policy == DownloadDeletePolicy.USE_GLOBAL) {
            DownloadDeletePolicy.NEVER
        } else {
            policy
        }
        val autoDeleteFinished = effective == DownloadDeletePolicy.AFTER_PLAYED
        prefs.edit()
            .putString(KEY_DEFAULT_DELETE_POLICY, effective.id)
            .putBoolean(KEY_AUTO_DELETE_FINISHED, autoDeleteFinished)
            .apply()
        _defaultDeletePolicy.value = effective
        _autoDeleteFinishedDownloads.value = autoDeleteFinished
    }

    fun setAutoSkipGlobalEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_SKIP, enabled).apply()
        _autoSkipGlobalEnabled.value = enabled
    }

    fun setSelectedWhisperModel(model: WhisperModelType) {
        prefs.edit().putString(KEY_WHISPER_MODEL, model.id).apply()
        _selectedWhisperModel.value = model
    }

    fun toggleSponsorBlockCategory(category: String, enabled: Boolean) {
        val updated = _sponsorBlockCategories.value.toMutableSet()
        if (enabled) updated.add(category) else updated.remove(category)
        prefs.edit().putStringSet(KEY_SPONSORBLOCK_CATEGORIES, updated).apply()
        _sponsorBlockCategories.value = updated
    }

    fun setHidePlayedItems(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_HIDE_PLAYED, enabled).apply()
        _hidePlayedItems.value = enabled
    }

    fun setAutoDeleteFinishedDownloads(enabled: Boolean) {
        val policy = if (enabled) {
            DownloadDeletePolicy.AFTER_PLAYED
        } else if (_defaultDeletePolicy.value == DownloadDeletePolicy.AFTER_PLAYED) {
            DownloadDeletePolicy.NEVER
        } else {
            _defaultDeletePolicy.value
        }
        prefs.edit()
            .putBoolean(KEY_AUTO_DELETE_FINISHED, enabled)
            .putString(KEY_DEFAULT_DELETE_POLICY, policy.id)
            .apply()
        _autoDeleteFinishedDownloads.value = enabled
        _defaultDeletePolicy.value = policy
    }

    fun setMaxKeptDownloadsPerFeed(count: Int) {
        val sanitized = count.coerceAtLeast(0)
        prefs.edit().putInt(KEY_MAX_KEPT_DOWNLOADS, sanitized).apply()
        _maxKeptDownloadsPerFeed.value = sanitized
    }

    fun setAutoScanAdsOnForeground(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_SCAN_FOREGROUND, enabled).apply()
        _autoScanAdsOnForeground.value = enabled
    }

    fun setSkipSilenceEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SKIP_SILENCE, enabled).apply()
        _skipSilenceEnabled.value = enabled
    }

    fun setVoiceBoostEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_VOICE_BOOST, enabled).apply()
        _voiceBoostEnabled.value = enabled
    }

    fun setSeekBackSec(seconds: Int) {
        val sanitized = seconds.coerceIn(5, 120)
        prefs.edit().putInt(KEY_SEEK_BACK_SEC, sanitized).apply()
        _seekBackSec.value = sanitized
    }

    fun setSeekForwardSec(seconds: Int) {
        val sanitized = seconds.coerceIn(5, 180)
        prefs.edit().putInt(KEY_SEEK_FORWARD_SEC, sanitized).apply()
        _seekForwardSec.value = sanitized
    }

    fun setQueueSortOrder(order: QueueSortOrder) {
        prefs.edit().putString(KEY_QUEUE_SORT_ORDER, order.id).apply()
        _queueSortOrder.value = order
    }

    companion object {
        private const val KEY_WIFI_ONLY = "wifi_only_downloads"
        private const val KEY_AUTO_DOWNLOAD_NEWEST_PODCASTS = "auto_download_newest_podcasts"
        private const val KEY_DEFAULT_AUTO_DOWNLOAD_COUNT = "default_auto_download_count"
        private const val KEY_DEFAULT_DELETE_POLICY = "default_delete_policy"
        private const val KEY_AUTO_SKIP = "auto_skip_global"
        private const val KEY_WHISPER_MODEL = "selected_whisper_model"
        private const val KEY_SPONSORBLOCK_CATEGORIES = "sponsorblock_categories"
        private const val KEY_HIDE_PLAYED = "hide_played_items"
        private const val KEY_AUTO_DELETE_FINISHED = "auto_delete_finished_downloads"
        private const val KEY_MAX_KEPT_DOWNLOADS = "max_kept_downloads_per_feed"
        private const val KEY_AUTO_SCAN_FOREGROUND = "auto_scan_ads_on_foreground"
        private const val KEY_SKIP_SILENCE = "skip_silence_enabled"
        private const val KEY_VOICE_BOOST = "voice_boost_enabled"
        private const val KEY_SEEK_BACK_SEC = "seek_back_sec"
        private const val KEY_SEEK_FORWARD_SEC = "seek_forward_sec"
        private const val KEY_QUEUE_SORT_ORDER = "queue_sort_order"

        val SEEK_BACK_OPTIONS = listOf(10, 15, 30)
        val SEEK_FORWARD_OPTIONS = listOf(15, 30, 45, 60)
        val MAX_KEPT_OPTIONS = listOf(0, 1, 2, 3, 5)
        val DOWNLOAD_COUNT_OPTIONS = listOf(1, 2, 3, 5, 10)

        val ALL_SPONSORBLOCK_CATEGORIES = listOf(
            "sponsor",
            "selfpromo",
            "interaction",
            "intro",
            "outro"
        )

        val DEFAULT_CATEGORIES = setOf(
            "sponsor",
            "selfpromo",
            "interaction",
            "intro",
            "outro"
        )
    }
}
