package com.audiostream.ai.ui.player

import android.content.res.Configuration
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.audiostream.ai.R
import com.audiostream.ai.data.local.entity.MediaItemEntity
import com.audiostream.ai.data.local.entity.SkipSegmentEntity
import com.audiostream.ai.ui.theme.AiCoreViolet
import com.audiostream.ai.ui.theme.Indigo400
import com.audiostream.ai.ui.theme.Indigo950
import com.audiostream.ai.ui.theme.Slate200
import com.audiostream.ai.ui.theme.Slate50
import com.audiostream.ai.ui.theme.Slate800
import com.audiostream.ai.ui.theme.Slate900
import com.audiostream.ai.ui.theme.Slate950
import com.audiostream.ai.ui.theme.SponsorAmber

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingSheet(
    state: PlayerUiState,
    player: Player?,
    isGeneratingInsights: Boolean,
    onDismiss: () -> Unit,
    onSeek: (Long) -> Unit,
    onTogglePlayPause: () -> Unit,
    onReplay15: () -> Unit,
    onForward30: () -> Unit,
    onSpeedSelected: (Float) -> Unit,
    onSleepTimerSelected: (Int) -> Unit,
    onToggleAutoSkip: () -> Unit,
    onToggleSkipSilence: () -> Unit,
    onToggleVoiceBoost: () -> Unit,
    onSetVideoMode: (Boolean) -> Unit,
    onEnterFullscreen: () -> Unit,
    onGenerateInsights: (String) -> Unit
) {
    val item = state.currentItem ?: return
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    if (isLandscape) {
        BackHandler(onBack = onDismiss)
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Slate900,
            contentColor = Slate50
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Minimize player",
                            tint = Slate50
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Left pane: Video / Artwork + Audio/Video toggle
                    Column(
                        modifier = Modifier
                            .weight(0.52f)
                            .fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        MediaPreviewSection(
                            item = item,
                            isVideoMode = state.isVideoMode,
                            player = player,
                            isLandscape = true,
                            onSetVideoMode = onSetVideoMode,
                            onEnterFullscreen = onEnterFullscreen
                        )
                    }

                    // Right pane: Scrollable playback controls, details, and AI insights
                    Column(
                        modifier = Modifier
                            .weight(0.48f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(end = 4.dp, bottom = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        PlayerControlsSection(
                            item = item,
                            state = state,
                            isGeneratingInsights = isGeneratingInsights,
                            showTitleHeader = false,
                            onSeek = onSeek,
                            onTogglePlayPause = onTogglePlayPause,
                            onReplay15 = onReplay15,
                            onForward30 = onForward30,
                            onSpeedSelected = onSpeedSelected,
                            onSleepTimerSelected = onSleepTimerSelected,
                            onToggleAutoSkip = onToggleAutoSkip,
                            onToggleSkipSilence = onToggleSkipSilence,
                            onToggleVoiceBoost = onToggleVoiceBoost,
                            onGenerateInsights = onGenerateInsights
                        )
                    }
                }
            }
        }
    } else {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            sheetMaxWidth = Dp.Unspecified,
            containerColor = Slate900,
            contentColor = Slate50
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                MediaPreviewSection(
                    item = item,
                    isVideoMode = state.isVideoMode,
                    player = player,
                    isLandscape = false,
                    onSetVideoMode = onSetVideoMode,
                    onEnterFullscreen = onEnterFullscreen
                )

                Spacer(modifier = Modifier.height(20.dp))

                PlayerControlsSection(
                    item = item,
                    state = state,
                    isGeneratingInsights = isGeneratingInsights,
                    showTitleHeader = true,
                    onSeek = onSeek,
                    onTogglePlayPause = onTogglePlayPause,
                    onReplay15 = onReplay15,
                    onForward30 = onForward30,
                    onSpeedSelected = onSpeedSelected,
                    onSleepTimerSelected = onSleepTimerSelected,
                    onToggleAutoSkip = onToggleAutoSkip,
                    onToggleSkipSilence = onToggleSkipSilence,
                    onToggleVoiceBoost = onToggleVoiceBoost,
                    onGenerateInsights = onGenerateInsights
                )
            }
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun MediaPreviewSection(
    item: MediaItemEntity,
    isVideoMode: Boolean,
    player: Player?,
    isLandscape: Boolean,
    onSetVideoMode: (Boolean) -> Unit,
    onEnterFullscreen: () -> Unit
) {
    val isYouTube = item.type == MediaItemEntity.TYPE_YOUTUBE

    if (isYouTube) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = !isVideoMode,
                onClick = { if (isVideoMode) onSetVideoMode(false) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Headphones,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                label = { Text("Audio Only") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Indigo950,
                    selectedLabelColor = Indigo400,
                    selectedLeadingIconColor = Indigo400
                )
            )
            FilterChip(
                selected = isVideoMode,
                onClick = { if (!isVideoMode) onSetVideoMode(true) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Videocam,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                label = { Text("Video") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = SponsorAmber.copy(alpha = 0.25f),
                    selectedLabelColor = SponsorAmber,
                    selectedLeadingIconColor = SponsorAmber
                )
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
    }

    if (isYouTube && isVideoMode && player != null) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(16.dp))
                .background(Slate950),
            contentAlignment = Alignment.Center
        ) {
            AndroidView(
                factory = { ctx ->
                    val view = LayoutInflater.from(ctx)
                        .inflate(R.layout.video_player_view, null, false) as PlayerView
                    view.layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    view.player = player
                    view
                },
                update = { view ->
                    if (view.player !== player) {
                        view.player = player
                    }
                },
                onRelease = { view ->
                    view.player = null
                },
                modifier = Modifier.fillMaxSize()
            )

            IconButton(
                onClick = onEnterFullscreen,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f))
                    .size(40.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Fullscreen,
                    contentDescription = "Fullscreen video",
                    tint = Slate50,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    } else {
        val artworkFraction = if (isLandscape) 0.56f else 0.62f
        Box(
            modifier = Modifier
                .fillMaxWidth(artworkFraction)
                .aspectRatio(1f)
                .clip(RoundedCornerShape(24.dp))
                .background(Slate800),
            contentAlignment = Alignment.Center
        ) {
            if (!item.artworkUrl.isNullOrBlank()) {
                AsyncImage(
                    model = item.artworkUrl,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = Indigo400,
                    modifier = Modifier.size(72.dp)
                )
            }
        }
    }
}

@Composable
private fun PlayerControlsSection(
    item: MediaItemEntity,
    state: PlayerUiState,
    isGeneratingInsights: Boolean,
    showTitleHeader: Boolean,
    onSeek: (Long) -> Unit,
    onTogglePlayPause: () -> Unit,
    onReplay15: () -> Unit,
    onForward30: () -> Unit,
    onSpeedSelected: (Float) -> Unit,
    onSleepTimerSelected: (Int) -> Unit,
    onToggleAutoSkip: () -> Unit,
    onToggleSkipSilence: () -> Unit,
    onToggleVoiceBoost: () -> Unit,
    onGenerateInsights: (String) -> Unit
) {
    val sponsorCount = state.skipSegments.count { it.source == SkipSegmentEntity.SOURCE_SPONSORBLOCK }
    val aiCoreCount = state.skipSegments.count { it.source == SkipSegmentEntity.SOURCE_AICORE_AD }

    if (showTitleHeader) {
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(4.dp))
    }
    Text(
        text = item.author,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth()
    )

    Spacer(modifier = Modifier.height(14.dp))

    AdMarkerScrubBar(
        positionMs = state.positionMs,
        durationMs = state.durationMs,
        skipSegments = state.skipSegments,
        onSeek = onSeek
    )

    if (sponsorCount > 0 || aiCoreCount > 0) {
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (sponsorCount > 0) {
                LegendDot(color = SponsorAmber, label = "SponsorBlock ($sponsorCount)")
            }
            if (aiCoreCount > 0) {
                LegendDot(color = AiCoreViolet, label = "AICore Ads ($aiCoreCount)")
            }
        }
    }

    Spacer(modifier = Modifier.height(18.dp))

    // Primary transport controls (all >= 48dp touch targets)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            IconButton(
                onClick = onReplay15,
                modifier = Modifier.size(56.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Replay10,
                    contentDescription = "Replay ${state.seekBackSec} seconds",
                    tint = Slate50,
                    modifier = Modifier.size(34.dp)
                )
            }
            Text("-${state.seekBackSec}s", style = MaterialTheme.typography.bodySmall)
        }

        FilledIconButton(
            onClick = onTogglePlayPause,
            modifier = Modifier.size(72.dp),
            shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = Indigo400,
                contentColor = Slate950
            )
        ) {
            if (state.isBuffering) {
                CircularProgressIndicator(
                    modifier = Modifier.size(30.dp),
                    strokeWidth = 3.dp,
                    color = Slate950
                )
            } else {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                    modifier = Modifier.size(40.dp)
                )
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            IconButton(
                onClick = onForward30,
                modifier = Modifier.size(56.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Forward30,
                    contentDescription = "Forward ${state.seekForwardSec} seconds",
                    tint = Slate50,
                    modifier = Modifier.size(34.dp)
                )
            }
            Text("+${state.seekForwardSec}s", style = MaterialTheme.typography.bodySmall)
        }
    }

    Spacer(modifier = Modifier.height(18.dp))

    // Auto-skip toggle for current track
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Slate800)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Rounded.SkipNext,
            contentDescription = null,
            tint = if (state.isAutoSkipDisabledForTrack) MaterialTheme.colorScheme.onSurfaceVariant else AiCoreViolet
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("Auto-Skip Ads", style = MaterialTheme.typography.titleMedium)
            Text(
                text = if (state.isAutoSkipDisabledForTrack) "Paused for this track" else "Skipping flagged segments",
                style = MaterialTheme.typography.bodySmall
            )
        }
        Switch(
            checked = !state.isAutoSkipDisabledForTrack,
            onCheckedChange = { onToggleAutoSkip() }
        )
    }

    Spacer(modifier = Modifier.height(12.dp))

    // Quick audio enhancements (Skip Silence & Car Voice Boost)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = state.skipSilenceEnabled,
            onClick = onToggleSkipSilence,
            label = { Text("Skip Silence") },
            modifier = Modifier.weight(1f)
        )
        FilterChip(
            selected = state.voiceBoostEnabled,
            onClick = onToggleVoiceBoost,
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.RecordVoiceOver,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
            },
            label = { Text("Voice Boost") },
            modifier = Modifier.weight(1f)
        )
    }

    Spacer(modifier = Modifier.height(14.dp))

    // Playback speed selector (0.75x to 2.5x)
    Text(
        text = "Playback Speed",
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(modifier = Modifier.height(6.dp))
    val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        speeds.forEach { speed ->
            FilterChip(
                selected = kotlin.math.abs(state.playbackSpeed - speed) < 0.01f,
                onClick = { onSpeedSelected(speed) },
                label = { Text("${speed}x") }
            )
        }
    }

    Spacer(modifier = Modifier.height(12.dp))

    // Sleep timer selector
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Rounded.Bedtime,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        val timerText = if (state.sleepTimerRemainingSec > 0) {
            val m = state.sleepTimerRemainingSec / 60
            val s = state.sleepTimerRemainingSec % 60
            "Sleep Timer (%d:%02d)".format(m, s)
        } else {
            "Sleep Timer"
        }
        Text(text = timerText, style = MaterialTheme.typography.labelMedium)
    }
    Spacer(modifier = Modifier.height(6.dp))
    val timerOptions = listOf(0 to "Off", 15 to "15m", 30 to "30m", 45 to "45m", 60 to "60m")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        timerOptions.forEach { (mins, label) ->
            val isSelected = if (mins == 0) {
                state.sleepTimerRemainingSec == 0
            } else {
                state.sleepTimerRemainingSec in ((mins - 1) * 60 + 1)..(mins * 60)
            }
            FilterChip(
                selected = isSelected,
                onClick = { onSleepTimerSelected(mins) },
                label = { Text(label) }
            )
        }
    }

    // Episode Details / Show Notes from RSS or YouTube
    val episodeDescription = item.description?.takeIf { it.isNotBlank() }
    if (episodeDescription != null) {
        var notesExpanded by remember(item.id) { mutableStateOf(false) }
        Spacer(modifier = Modifier.height(18.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Slate800)
                .clickable { notesExpanded = !notesExpanded }
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Episode Details",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (notesExpanded) "Show less" else "Show more",
                    style = MaterialTheme.typography.labelMedium,
                    color = Indigo400
                )
            }
            Text(
                text = episodeDescription,
                style = MaterialTheme.typography.bodySmall,
                color = Slate200,
                maxLines = if (notesExpanded) Int.MAX_VALUE else 5,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    // On-device Gemini Nano Episode Summary & Clickable Chapters
    val insights = state.aiInsights
    if (insights != null || item.transcriptionStatus == MediaItemEntity.TRANSCRIPTION_TRANSCRIBED) {
        Spacer(modifier = Modifier.height(18.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Slate800)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = AiCoreViolet,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("AI Summary & Chapters", style = MaterialTheme.typography.titleMedium)
            }

            if (insights == null) {
                Text(
                    text = "Generate 3 key takeaways and clickable chapters offline with Gemini Nano.",
                    style = MaterialTheme.typography.bodySmall
                )
                Button(
                    onClick = { onGenerateInsights(item.id) },
                    enabled = !isGeneratingInsights
                ) {
                    if (isGeneratingInsights) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Slate950
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Generating...")
                    } else {
                        Text("Generate AI Summary & Chapters")
                    }
                }
            } else {
                insights.bullets.forEach { bullet ->
                    Text(
                        text = "• $bullet",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Slate200
                    )
                }
                if (insights.chapters.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Chapters", style = MaterialTheme.typography.labelMedium)
                    insights.chapters.forEach { chapter ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Slate900)
                                .clickable { onSeek(chapter.startMs) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = formatTime(chapter.startMs),
                                style = MaterialTheme.typography.labelMedium,
                                color = Indigo400
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = chapter.title,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = label, style = MaterialTheme.typography.bodySmall)
    }
}
