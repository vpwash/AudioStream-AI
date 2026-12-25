package com.audiostream.ai.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.audiostream.ai.ai.AiCoreStatus
import com.audiostream.ai.ai.WhisperModelDownloadState
import com.audiostream.ai.data.local.AppPreferences
import com.audiostream.ai.data.local.DownloadDeletePolicy
import com.audiostream.ai.data.local.WhisperModelType
import com.audiostream.ai.data.remote.GitHubReleaseInfo
import com.audiostream.ai.data.update.AppUpdateState
import com.audiostream.ai.ui.theme.AiCoreViolet
import com.audiostream.ai.ui.theme.ErrorRose
import com.audiostream.ai.ui.theme.Indigo400
import com.audiostream.ai.ui.theme.Slate400
import com.audiostream.ai.ui.theme.Slate50
import com.audiostream.ai.ui.theme.Slate800
import com.audiostream.ai.ui.theme.Slate900
import com.audiostream.ai.ui.theme.SponsorAmber
import com.audiostream.ai.ui.theme.SuccessEmerald
import java.util.Locale

@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onRefreshAiCore: () -> Unit,
    onDownloadAiCore: () -> Unit,
    onToggleWifiOnly: (Boolean) -> Unit,
    onToggleAutoDownloadNewestPodcasts: (Boolean) -> Unit,
    onSelectDefaultAutoDownloadCount: (Int) -> Unit,
    onSelectDefaultDeletePolicy: (DownloadDeletePolicy) -> Unit,
    onToggleAutoDeleteFinished: (Boolean) -> Unit,
    onSelectMaxKeptDownloads: (Int) -> Unit,
    onToggleAutoScanForeground: (Boolean) -> Unit,
    onToggleGlobalAutoSkip: (Boolean) -> Unit,
    onToggleSkipSilence: (Boolean) -> Unit,
    onToggleVoiceBoost: (Boolean) -> Unit,
    onSelectSeekBackSec: (Int) -> Unit,
    onSelectSeekForwardSec: (Int) -> Unit,
    onSelectWhisperModel: (WhisperModelType) -> Unit,
    onDownloadWhisperModel: (WhisperModelType) -> Unit,
    onDeleteWhisperModel: (WhisperModelType) -> Unit,
    onTranscribePending: () -> Unit,
    onToggleSponsorCategory: (String, Boolean) -> Unit,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: (GitHubReleaseInfo) -> Unit,
    onInstallUpdate: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(text = "Settings", style = MaterialTheme.typography.headlineMedium)
            Text(
                text = "Models, AICore readiness & skip preferences",
                style = MaterialTheme.typography.bodySmall
            )
            if (!state.statusMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = state.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = Indigo400
                )
            }
        }

        // In-app GitHub Releases updater card
        item {
            AppUpdateCard(
                currentVersionName = state.appVersionName,
                updateState = state.updateState,
                onCheckForUpdates = onCheckForUpdates,
                onDownloadUpdate = onDownloadUpdate,
                onInstallUpdate = onInstallUpdate
            )
        }

        // AICore Gemini Nano status card
        item {
            val statusColor = when (state.aiCoreStatus) {
                AiCoreStatus.AVAILABLE -> SuccessEmerald
                AiCoreStatus.DOWNLOADABLE, AiCoreStatus.DOWNLOADING -> SponsorAmber
                AiCoreStatus.UNAVAILABLE -> ErrorRose
                AiCoreStatus.UNKNOWN -> Slate400
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Slate900)
                    .padding(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = AiCoreViolet)
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("AICore Gemini Nano", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Status: ${state.aiCoreStatus.name}",
                            style = MaterialTheme.typography.bodySmall,
                            color = statusColor
                        )
                    }
                    IconButton(onClick = onRefreshAiCore, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Recheck AICore", tint = Slate50)
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Stage 2 ad-boundary classification & summaries require foreground execution and an intact locked bootloader on Pixel hardware.",
                    style = MaterialTheme.typography.bodySmall
                )

                Spacer(modifier = Modifier.height(6.dp))
                ToggleRow(
                    title = "Auto-Scan on App Open",
                    subtitle = "Automatically run Gemini Nano ad scans on pending transcripts when opening the app",
                    checked = state.autoScanAdsOnForeground,
                    onCheckedChange = onToggleAutoScanForeground
                )

                if (state.aiCoreStatus == AiCoreStatus.DOWNLOADABLE) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(onClick = onDownloadAiCore) {
                        Text("Download Gemini Nano")
                    }
                } else if (state.aiCoreStatus == AiCoreStatus.DOWNLOADING) {
                    Spacer(modifier = Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { state.aiCoreDownloadProgress },
                        modifier = Modifier.fillMaxWidth(),
                        color = AiCoreViolet,
                        trackColor = Slate800
                    )
                }
            }
        }

        // Offline Whisper model cards
        item {
            Text(text = "Offline Whisper Models", style = MaterialTheme.typography.titleMedium)
        }

        WhisperModelType.entries.forEach { model ->
            item(key = model.id) {
                WhisperModelCard(
                    model = model,
                    selected = state.selectedWhisperModel == model,
                    downloadState = state.whisperStates[model] ?: WhisperModelDownloadState(),
                    onSelect = { onSelectWhisperModel(model) },
                    onDownload = { onDownloadWhisperModel(model) },
                    onDelete = { onDeleteWhisperModel(model) }
                )
            }
        }

        item {
            OutlinedButton(
                onClick = onTranscribePending,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Transcribe Pending Downloads")
            }
        }

        // Playback & download toggles
        item {
            Text(text = "Downloads & Storage", style = MaterialTheme.typography.titleMedium)
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Slate900)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                ToggleRow(
                    title = "Wi-Fi Only Downloads",
                    subtitle = "Constrain background episode downloads to unmetered Wi-Fi",
                    checked = state.wifiOnlyDownloads,
                    onCheckedChange = onToggleWifiOnly
                )
                ToggleRow(
                    title = "Auto-Download Newest Podcasts",
                    subtitle = if (state.wifiOnlyDownloads) {
                        "Global RSS fallback on Wi-Fi (you can also toggle download per podcast or YouTube channel)"
                    } else {
                        "Global RSS fallback (you can also toggle download per podcast or YouTube channel)"
                    },
                    checked = state.autoDownloadNewestPodcasts,
                    onCheckedChange = onToggleAutoDownloadNewestPodcasts
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text("Default Episodes to Download", style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppPreferences.DOWNLOAD_COUNT_OPTIONS.forEach { count ->
                        FilterChip(
                            selected = state.defaultAutoDownloadCount == count,
                            onClick = { onSelectDefaultAutoDownloadCount(count) },
                            label = { Text("$count") }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text("Default: When to Delete Downloads", style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DownloadDeletePolicy.GLOBAL_OPTIONS.forEach { policy ->
                        FilterChip(
                            selected = state.defaultDeletePolicy == policy,
                            onClick = { onSelectDefaultDeletePolicy(policy) },
                            label = { Text(policy.label) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                ToggleRow(
                    title = "Auto-Delete Finished Downloads",
                    subtitle = "Shortcut for setting default delete policy to After Played",
                    checked = state.autoDeleteFinishedDownloads,
                    onCheckedChange = onToggleAutoDeleteFinished
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text("Keep Latest Downloads per Show", style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppPreferences.MAX_KEPT_OPTIONS.forEach { count ->
                        FilterChip(
                            selected = state.maxKeptDownloadsPerFeed == count,
                            onClick = { onSelectMaxKeptDownloads(count) },
                            label = { Text(if (count == 0) "All" else "$count") }
                        )
                    }
                }
            }
        }

        item {
            Text(text = "Playback & Driving", style = MaterialTheme.typography.titleMedium)
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Slate900)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                ToggleRow(
                    title = "Global Auto-Skip",
                    subtitle = "Automatically skip SponsorBlock and AICore ad segments",
                    checked = state.autoSkipGlobalEnabled,
                    onCheckedChange = onToggleGlobalAutoSkip
                )
                ToggleRow(
                    title = "Skip Silence",
                    subtitle = "Shorten silent pauses during spoken podcasts and videos",
                    checked = state.skipSilenceEnabled,
                    onCheckedChange = onToggleSkipSilence
                )
                ToggleRow(
                    title = "Voice Boost",
                    subtitle = "Boost spoken volume (+7.5 dB) for driving or outdoor listening",
                    checked = state.voiceBoostEnabled,
                    onCheckedChange = onToggleVoiceBoost
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text("Skip Back Duration (Phone & Steering Wheel)", style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppPreferences.SEEK_BACK_OPTIONS.forEach { sec ->
                        FilterChip(
                            selected = state.seekBackSec == sec,
                            onClick = { onSelectSeekBackSec(sec) },
                            label = { Text("-${sec}s") }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text("Skip Forward Duration (Phone & Steering Wheel)", style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppPreferences.SEEK_FORWARD_OPTIONS.forEach { sec ->
                        FilterChip(
                            selected = state.seekForwardSec == sec,
                            onClick = { onSelectSeekForwardSec(sec) },
                            label = { Text("+${sec}s") }
                        )
                    }
                }
            }
        }

        // SponsorBlock category preferences
        item {
            Text(text = "SponsorBlock Categories", style = MaterialTheme.typography.titleMedium)
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Slate900)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                AppPreferences.ALL_SPONSORBLOCK_CATEGORIES.forEach { category ->
                    ToggleRow(
                        title = category.replaceFirstChar { it.uppercase() },
                        subtitle = "Skip YouTube '$category' segments",
                        checked = category in state.sponsorBlockCategories,
                        onCheckedChange = { enabled -> onToggleSponsorCategory(category, enabled) }
                    )
                }
            }
        }
    }
}

@Composable
private fun WhisperModelCard(
    model: WhisperModelType,
    selected: Boolean,
    downloadState: WhisperModelDownloadState,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Slate900)
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = onSelect)
            Column(modifier = Modifier.weight(1f)) {
                Text(model.displayName, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = when {
                        downloadState.isDownloaded -> "Installed (${model.approxSizeLabel})"
                        downloadState.isDownloading -> "Downloading ${(downloadState.progress * 100).toInt()}%"
                        downloadState.error != null -> "Error: ${downloadState.error}"
                        else -> "Not downloaded (${model.approxSizeLabel})"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        downloadState.isDownloaded -> SuccessEmerald
                        downloadState.error != null -> ErrorRose
                        else -> Slate400
                    }
                )
            }

            if (downloadState.isDownloaded) {
                IconButton(onClick = onDelete, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete model", tint = Slate400)
                }
            } else if (!downloadState.isDownloading) {
                IconButton(onClick = onDownload, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.Download, contentDescription = "Download model", tint = Indigo400)
                }
            }
        }
        if (downloadState.isDownloading) {
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { downloadState.progress },
                modifier = Modifier.fillMaxWidth(),
                color = Indigo400,
                trackColor = Slate800
            )
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun AppUpdateCard(
    currentVersionName: String,
    updateState: AppUpdateState,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: (GitHubReleaseInfo) -> Unit,
    onInstallUpdate: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Slate900)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = Indigo400)
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("App Updates", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Current version: v${currentVersionName.ifBlank { "1.0.0" }} • GitHub Releases",
                    style = MaterialTheme.typography.bodySmall,
                    color = Slate400
                )
            }
            if (updateState !is AppUpdateState.Checking && updateState !is AppUpdateState.Downloading) {
                IconButton(onClick = onCheckForUpdates, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Check for updates", tint = Slate50)
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        when (updateState) {
            AppUpdateState.Idle -> {
                OutlinedButton(
                    onClick = onCheckForUpdates,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Check GitHub for New Build")
                }
            }

            AppUpdateState.Checking -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Indigo400
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Checking GitHub Releases...",
                        style = MaterialTheme.typography.bodySmall,
                        color = Slate400
                    )
                }
            }

            is AppUpdateState.UpToDate -> {
                Text(
                    text = "You're on the latest build (v${updateState.currentVersion}).",
                    style = MaterialTheme.typography.bodySmall,
                    color = SuccessEmerald
                )
            }

            is AppUpdateState.UpdateAvailable -> {
                val release = updateState.release
                val sizeLabel = formatApkSize(release.apkSizeBytes)
                Text(
                    text = "New build available: ${release.releaseName}${if (sizeLabel != null) " ($sizeLabel)" else ""}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SuccessEmerald
                )
                if (release.releaseNotes.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = release.releaseNotes,
                        style = MaterialTheme.typography.bodySmall,
                        color = Slate400,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { onDownloadUpdate(release) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Download & Install ${release.tagName}")
                }
            }

            is AppUpdateState.Downloading -> {
                val pct = (updateState.progress * 100f).toInt().coerceIn(0, 100)
                Text(
                    text = "Downloading ${updateState.release.apkName} ($pct%)...",
                    style = MaterialTheme.typography.bodySmall,
                    color = Indigo400
                )
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { updateState.progress },
                    modifier = Modifier.fillMaxWidth(),
                    color = Indigo400,
                    trackColor = Slate800
                )
            }

            is AppUpdateState.ReadyToInstall -> {
                Text(
                    text = "Update ${updateState.release.tagName} downloaded and ready to install.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SuccessEmerald
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = onInstallUpdate,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Install Update")
                }
            }

            is AppUpdateState.NeedsInstallPermission -> {
                Text(
                    text = "Allow 'Install unknown apps' for AudioStream AI in Android Settings, then tap Install Update.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SponsorAmber
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = onInstallUpdate,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Install Update")
                }
            }

            is AppUpdateState.Error -> {
                Text(
                    text = updateState.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = ErrorRose
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onCheckForUpdates,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Retry Update Check")
                }
            }
        }
    }
}

private fun formatApkSize(bytes: Long): String? {
    if (bytes <= 0L) return null
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}
