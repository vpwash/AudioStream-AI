package com.audiostream.ai.ui.feeds

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.audiostream.ai.data.local.AppPreferences
import com.audiostream.ai.data.local.DownloadDeletePolicy
import com.audiostream.ai.data.local.entity.FeedSourceEntity
import com.audiostream.ai.ui.theme.Slate700
import com.audiostream.ai.ui.theme.Slate900

@Composable
fun ShowSettingsDialog(
    feed: FeedSourceEntity,
    onDismiss: () -> Unit,
    onSave: (
        playbackSpeed: Float?,
        introSkipSec: Int,
        outroSkipSec: Int,
        autoDownloadEnabled: Boolean,
        autoDownloadCount: Int,
        deletePolicy: DownloadDeletePolicy
    ) -> Unit
) {
    var autoDownloadEnabled by remember(feed.id) { mutableStateOf(feed.autoDownloadEnabled) }
    var downloadCount by remember(feed.id) { mutableStateOf(feed.autoDownloadCount.coerceAtLeast(1)) }
    var deletePolicy by remember(feed.id) { mutableStateOf(DownloadDeletePolicy.fromId(feed.deletePolicy)) }
    var selectedSpeed by remember(feed.id) { mutableStateOf(feed.playbackSpeed) }
    var introText by remember(feed.id) {
        mutableStateOf(if (feed.introSkipSec > 0) feed.introSkipSec.toString() else "")
    }
    var outroText by remember(feed.id) {
        mutableStateOf(if (feed.outroSkipSec > 0) feed.outroSkipSec.toString() else "")
    }
    val speeds = listOf<Float?>(null, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Slate900,
        title = { Text("Channel Settings") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = feed.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-Download Channel", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "Automatically download latest episodes for offline playback & AI ad-skipping",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = autoDownloadEnabled,
                        onCheckedChange = { autoDownloadEnabled = it }
                    )
                }

                Text("Episodes to Download", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AppPreferences.DOWNLOAD_COUNT_OPTIONS.forEach { count ->
                        FilterChip(
                            selected = downloadCount == count,
                            onClick = { downloadCount = count },
                            label = { Text("$count") }
                        )
                    }
                }

                Text("When to Delete Downloads", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DownloadDeletePolicy.CHANNEL_OPTIONS.forEach { policy ->
                        FilterChip(
                            selected = deletePolicy == policy,
                            onClick = { deletePolicy = policy },
                            label = { Text(policy.label) }
                        )
                    }
                }

                HorizontalDivider(color = Slate700)

                Text("Default Playback Speed", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    speeds.forEach { spd ->
                        FilterChip(
                            selected = selectedSpeed == spd,
                            onClick = { selectedSpeed = spd },
                            label = { Text(if (spd == null) "Default" else "${spd}x") }
                        )
                    }
                }
                OutlinedTextField(
                    value = introText,
                    onValueChange = { introText = it.filter(Char::isDigit).take(3) },
                    label = { Text("Skip Intro (seconds)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = outroText,
                    onValueChange = { outroText = it.filter(Char::isDigit).take(3) },
                    label = { Text("Skip Outro (seconds)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        selectedSpeed,
                        introText.toIntOrNull() ?: 0,
                        outroText.toIntOrNull() ?: 0,
                        autoDownloadEnabled,
                        downloadCount,
                        deletePolicy
                    )
                }
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
