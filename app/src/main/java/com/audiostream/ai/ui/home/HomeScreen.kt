package com.audiostream.ai.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.audiostream.ai.data.local.DownloadDeletePolicy
import com.audiostream.ai.data.local.entity.FeedSourceEntity
import com.audiostream.ai.data.local.entity.MediaItemEntity
import com.audiostream.ai.ui.feeds.ShowSettingsDialog
import com.audiostream.ai.ui.player.formatTime
import com.audiostream.ai.ui.theme.AiCoreViolet
import com.audiostream.ai.ui.theme.Indigo400
import com.audiostream.ai.ui.theme.Indigo950
import com.audiostream.ai.ui.theme.Slate200
import com.audiostream.ai.ui.theme.Slate400
import com.audiostream.ai.ui.theme.Slate50
import com.audiostream.ai.ui.theme.Slate800
import com.audiostream.ai.ui.theme.Slate900
import com.audiostream.ai.ui.theme.SponsorAmber
import com.audiostream.ai.ui.theme.SuccessEmerald

@Composable
fun HomeScreen(
    state: HomeUiState,
    currentPlayingId: String?,
    onFilterSelected: (QueueFilter) -> Unit,
    onSourceSelected: (String?) -> Unit,
    onToggleHidePlayed: () -> Unit,
    onCycleSortOrder: () -> Unit,
    onRefresh: () -> Unit,
    onPlayItem: (MediaItemEntity, List<MediaItemEntity>) -> Unit,
    onPlayNext: (MediaItemEntity) -> Unit,
    onMoveItem: (MediaItemEntity, Boolean) -> Unit,
    onMarkPlayed: (MediaItemEntity, Boolean) -> Unit,
    onRemoveItem: (MediaItemEntity) -> Unit,
    onRetryTranscription: (MediaItemEntity) -> Unit,
    onRescanAds: (MediaItemEntity) -> Unit,
    onDownloadItem: (MediaItemEntity) -> Unit,
    onDeleteDownload: (MediaItemEntity) -> Unit,
    onProcessPendingScans: () -> Unit,
    onUpdateChannelSettings: (String, Float?, Int, Int, Boolean, Int, DownloadDeletePolicy) -> Unit,
    onToggleChannelPreferVideo: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var showChannelSettingsFor by remember { mutableStateOf<FeedSourceEntity?>(null) }
    Column(modifier = modifier.fillMaxSize()) {
        // Header row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = "AudioStream AI", style = MaterialTheme.typography.headlineMedium)
                Text(
                    text = "${state.items.size} items in queue",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            IconButton(
                onClick = onRefresh,
                modifier = Modifier.size(48.dp)
            ) {
                if (state.isRefreshing) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Refresh feeds",
                        tint = Slate50
                    )
                }
            }
        }

        // Persistent AICore pending scan pill
        if (state.pendingScanCount > 0 || state.isScanningAds || state.scanStatusMessage != null) {
            val pillText = when {
                state.isScanningAds && !state.scanStatusMessage.isNullOrBlank() -> state.scanStatusMessage
                state.pendingScanCount > 0 ->
                    "${state.pendingScanCount} episode${if (state.pendingScanCount == 1) "" else "s"} ready for ad scanning — Tap to process"
                else -> state.scanStatusMessage.orEmpty()
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = AiCoreViolet.copy(alpha = 0.2f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clickable(enabled = !state.isScanningAds && state.pendingScanCount > 0) {
                        onProcessPendingScans()
                    }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (state.isScanningAds) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = AiCoreViolet
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = AiCoreViolet,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = pillText,
                        style = MaterialTheme.typography.labelMedium,
                        color = Slate50
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }

        // Filter, Hide Played, and Sort chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            QueueFilter.entries.forEach { filter ->
                FilterChip(
                    selected = state.selectedFilter == filter,
                    onClick = { onFilterSelected(filter) },
                    label = { Text(filter.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Indigo950,
                        selectedLabelColor = Indigo400
                    )
                )
            }
            FilterChip(
                selected = state.hidePlayed,
                onClick = onToggleHidePlayed,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.VisibilityOff,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                label = { Text("Hide Played") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Indigo950,
                    selectedLabelColor = Indigo400
                )
            )
            FilterChip(
                selected = false,
                onClick = onCycleSortOrder,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.SwapVert,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                label = { Text("Sort: ${state.sortOrder.label}") }
            )
        }

        // Selectable channel / podcast feed chips
        if (state.feeds.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.selectedSourceId == null,
                    onClick = { onSourceSelected(null) },
                    label = { Text("All Channels (Latest 5)") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = AiCoreViolet.copy(alpha = 0.25f),
                        selectedLabelColor = Slate50
                    )
                )
                state.feeds.forEach { feed ->
                    val isYouTube = feed.type != FeedSourceEntity.TYPE_PODCAST_RSS
                    val isSelected = state.selectedSourceId == feed.id
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSourceSelected(feed.id) },
                        leadingIcon = {
                            Icon(
                                imageVector = if (isYouTube) Icons.Rounded.VideoLibrary else Icons.Rounded.Podcasts,
                                contentDescription = null,
                                tint = if (isYouTube) SponsorAmber else Indigo400,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = {
                            Text(
                                text = feed.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = if (isYouTube) SponsorAmber.copy(alpha = 0.22f) else Indigo950,
                            selectedLabelColor = Slate50
                        )
                    )
                }
            }
        }

        val activeChannel = state.selectedSourceId?.let { id ->
            state.feeds.firstOrNull { it.id == id }
        }
        if (activeChannel != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${activeChannel.title} • All ${state.items.size} available",
                    style = MaterialTheme.typography.bodySmall,
                    color = Indigo400,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (activeChannel.type != FeedSourceEntity.TYPE_PODCAST_RSS) {
                    FilterChip(
                        selected = activeChannel.preferVideo,
                        onClick = {
                            onToggleChannelPreferVideo(activeChannel.id, !activeChannel.preferVideo)
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (activeChannel.preferVideo) Icons.Rounded.VideoLibrary else Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text(if (activeChannel.preferVideo) "Video" else "Audio") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = SponsorAmber.copy(alpha = 0.25f),
                            selectedLabelColor = SponsorAmber,
                            selectedLeadingIconColor = SponsorAmber
                        )
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                }
                IconButton(
                    onClick = { showChannelSettingsFor = activeChannel },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "Channel download settings",
                        tint = if (activeChannel.autoDownloadEnabled) SuccessEmerald else Slate400,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = { onSourceSelected(null) },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Back to all channels",
                        tint = Slate400,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        if (state.items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = Slate400,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Your unified queue is empty",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Open Sources to add a Podcast RSS feed, OPML backup, or YouTube URL.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = 100.dp
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(state.items, key = { it.id }) { item ->
                    val isNewest = item.id in state.newestItemIds
                    val availabilityLabel = QueueMetadataFormatter.formatRelativeAvailability(
                        publishedAtMs = item.publishedAt,
                        nowMs = state.nowMs
                    )
                    EpisodeCard(
                        item = item,
                        isPlayingCurrent = item.id == currentPlayingId,
                        isNewest = isNewest,
                        availabilityLabel = availabilityLabel,
                        onPlay = { onPlayItem(item, state.items) },
                        onPlayNext = { onPlayNext(item) },
                        onMoveUp = { onMoveItem(item, true) },
                        onMoveDown = { onMoveItem(item, false) },
                        onTogglePlayed = { onMarkPlayed(item, !item.isPlayed) },
                        onRetryTranscription = { onRetryTranscription(item) },
                        onRescanAds = { onRescanAds(item) },
                        onRemove = { onRemoveItem(item) },
                        onDownload = { onDownloadItem(item) },
                        onDeleteDownload = { onDeleteDownload(item) }
                    )
                }
            }
        }
    }

    showChannelSettingsFor?.let { feed ->
        ShowSettingsDialog(
            feed = feed,
            onDismiss = { showChannelSettingsFor = null },
            onSave = { speed, introSec, outroSec, autoDl, dlCount, delPolicy ->
                onUpdateChannelSettings(feed.id, speed, introSec, outroSec, autoDl, dlCount, delPolicy)
                showChannelSettingsFor = null
            }
        )
    }
}

@Composable
private fun EpisodeCard(
    item: MediaItemEntity,
    isPlayingCurrent: Boolean,
    isNewest: Boolean,
    availabilityLabel: String?,
    onPlay: () -> Unit,
    onPlayNext: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onTogglePlayed: () -> Unit,
    onRetryTranscription: () -> Unit,
    onRescanAds: () -> Unit,
    onRemove: () -> Unit,
    onDownload: () -> Unit,
    onDeleteDownload: () -> Unit
) {
    val badgeColor = if (item.type == MediaItemEntity.TYPE_YOUTUBE) SponsorAmber else Indigo400
    var showMenu by remember { mutableStateOf(false) }
    var isExpanded by remember(item.id) { mutableStateOf(false) }

    val progressFraction = if (!item.isPlayed && item.lastPositionMs > 0L && item.durationMs > 0L) {
        (item.lastPositionMs.toFloat() / item.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    val statusText = buildString {
        append(if (item.type == MediaItemEntity.TYPE_YOUTUBE) "YouTube" else "Podcast")
        if (item.durationMs > 0L) {
            append(" • ")
            append(formatTime(item.durationMs))
        }
        when {
            item.adScanStatus == MediaItemEntity.AD_SCAN_SCANNED -> append(" • Ad-Scanned")
            item.transcriptionStatus == MediaItemEntity.TRANSCRIPTION_TRANSCRIBING -> append(" • Transcribing")
            item.transcriptionStatus == MediaItemEntity.TRANSCRIPTION_TRANSCRIBED -> append(" • Ready to Scan")
            item.transcriptionStatus == MediaItemEntity.TRANSCRIPTION_FAILED -> append(" • Transcribe Failed")
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (item.isPlayed && !isPlayingCurrent) 0.68f else 1f)
            .clip(RoundedCornerShape(16.dp))
            .background(if (isPlayingCurrent) Indigo950 else Slate900)
            .clickable { isExpanded = !isExpanded }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Slate800),
                contentAlignment = Alignment.Center
            ) {
                if (!item.artworkUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = item.artworkUrl,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(56.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = badgeColor
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = item.author,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (isNewest || availabilityLabel != null || item.isPlayed) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isNewest) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(SuccessEmerald.copy(alpha = 0.18f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "NEWEST",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = SuccessEmerald
                                )
                            }
                        }
                        if (item.isPlayed) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Slate800)
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "PLAYED",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Slate400
                                )
                            }
                        }
                        if (availabilityLabel != null) {
                            Text(
                                text = availabilityLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = Slate200
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = badgeColor
                )
            }

            when (item.downloadStatus) {
                MediaItemEntity.DOWNLOAD_DOWNLOADING -> {
                    Box(
                        modifier = Modifier.size(40.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                }
                MediaItemEntity.DOWNLOAD_DOWNLOADED -> {
                    IconButton(
                        onClick = onDeleteDownload,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Downloaded - tap to remove",
                            tint = SuccessEmerald
                        )
                    }
                }
                else -> {
                    IconButton(
                        onClick = onDownload,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = "Download episode",
                            tint = Slate400
                        )
                    }
                }
            }

            Box {
                IconButton(
                    onClick = { showMenu = true },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "More actions",
                        tint = Slate400
                    )
                }
                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Play Next") },
                        onClick = {
                            showMenu = false
                            onPlayNext()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Move Up") },
                        onClick = {
                            showMenu = false
                            onMoveUp()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Move Down") },
                        onClick = {
                            showMenu = false
                            onMoveDown()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(if (item.isPlayed) "Mark Unplayed" else "Mark Played") },
                        onClick = {
                            showMenu = false
                            onTogglePlayed()
                        }
                    )
                    if (item.transcriptionStatus == MediaItemEntity.TRANSCRIPTION_TRANSCRIBED) {
                        DropdownMenuItem(
                            text = { Text("Re-Scan Ads (AI)") },
                            onClick = {
                                showMenu = false
                                onRescanAds()
                            }
                        )
                    }
                    if (item.downloadStatus == MediaItemEntity.DOWNLOAD_DOWNLOADED || !item.transcriptUrl.isNullOrBlank()) {
                        val hasRssTranscript = !item.transcriptUrl.isNullOrBlank()
                        DropdownMenuItem(
                            text = {
                                Text(
                                    when {
                                        item.transcriptionStatus == MediaItemEntity.TRANSCRIPTION_FAILED ->
                                            if (hasRssTranscript) "Retry RSS Transcript" else "Retry Transcribe"
                                        hasRssTranscript -> "Fetch RSS Transcript"
                                        else -> "Transcribe (Whisper)"
                                    }
                                )
                            },
                            onClick = {
                                showMenu = false
                                onRetryTranscription()
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Remove from Queue") },
                        onClick = {
                            showMenu = false
                            onRemove()
                        }
                    )
                }
            }

            IconButton(
                onClick = onPlay,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = if (isPlayingCurrent) Icons.Rounded.GraphicEq else Icons.Rounded.PlayArrow,
                    contentDescription = "Play",
                    tint = Slate50
                )
            }
        }

        AnimatedVisibility(visible = isExpanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, bottom = 12.dp)
            ) {
                HorizontalDivider(color = Slate800)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Episode Details",
                        style = MaterialTheme.typography.labelMedium,
                        color = Indigo400,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.Rounded.ExpandLess,
                        contentDescription = "Collapse details",
                        tint = Slate400,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = item.description?.takeIf { it.isNotBlank() }
                        ?: "No episode details available yet. Tap Refresh to fetch show notes from the feed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Slate200
                )
            }
        }

        if (progressFraction > 0f) {
            LinearProgressIndicator(
                progress = { progressFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp),
                color = Indigo400,
                trackColor = Slate800
            )
        }
    }
}
