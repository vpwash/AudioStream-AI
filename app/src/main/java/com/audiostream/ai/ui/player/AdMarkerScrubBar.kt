package com.audiostream.ai.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.audiostream.ai.data.local.entity.SkipSegmentEntity
import com.audiostream.ai.ui.theme.AiCoreViolet
import com.audiostream.ai.ui.theme.Indigo400
import com.audiostream.ai.ui.theme.Slate50
import com.audiostream.ai.ui.theme.Slate700
import com.audiostream.ai.ui.theme.SponsorAmber
import java.util.Locale

@Composable
fun AdMarkerScrubBar(
    positionMs: Long,
    durationMs: Long,
    skipSegments: List<SkipSegmentEntity>,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val displayFraction = if (isDragging) {
        dragFraction
    } else {
        (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    }

    val displayPosMs = if (isDragging) {
        (dragFraction * safeDuration).toLong()
    } else {
        positionMs
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp) // Minimum 48dp touch target
                .pointerInput(safeDuration) {
                    detectTapGestures { offset ->
                        val fraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        onSeek((fraction * safeDuration).toLong())
                    }
                }
                .pointerInput(safeDuration) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            isDragging = true
                            dragFraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            dragFraction = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            onSeek((dragFraction * safeDuration).toLong())
                            isDragging = false
                        },
                        onDragCancel = {
                            isDragging = false
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
            ) {
                val trackHeight = 6.dp.toPx()
                val trackTop = (size.height - trackHeight) / 2f
                val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)

                // Base track
                drawRoundRect(
                    color = Slate700,
                    topLeft = Offset(0f, trackTop),
                    size = Size(size.width, trackHeight),
                    cornerRadius = corner
                )

                // Colored ad-skip spans behind progress thumb
                skipSegments.forEach { segment ->
                    val startFrac = (segment.startMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
                    val endFrac = (segment.endMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
                    if (endFrac > startFrac) {
                        val color = if (segment.source == SkipSegmentEntity.SOURCE_SPONSORBLOCK) {
                            SponsorAmber
                        } else {
                            AiCoreViolet
                        }
                        drawRoundRect(
                            color = color.copy(alpha = if (segment.isEnabled) 0.9f else 0.3f),
                            topLeft = Offset(startFrac * size.width, trackTop - 1.dp.toPx()),
                            size = Size(
                                width = ((endFrac - startFrac) * size.width).coerceAtLeast(3.dp.toPx()),
                                height = trackHeight + 2.dp.toPx()
                            ),
                            cornerRadius = corner
                        )
                    }
                }

                // Active playback progress
                drawRoundRect(
                    color = Indigo400,
                    topLeft = Offset(0f, trackTop),
                    size = Size(displayFraction * size.width, trackHeight),
                    cornerRadius = corner
                )

                // Playhead thumb
                drawCircle(
                    color = Slate50,
                    radius = if (isDragging) 9.dp.toPx() else 7.dp.toPx(),
                    center = Offset(displayFraction * size.width, size.height / 2f)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatTime(displayPosMs),
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                text = formatTime(durationMs),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

fun formatTime(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L).toInt()
    val hours = totalSec / 3600
    val minutes = (totalSec % 3600) / 60
    val seconds = totalSec % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}
