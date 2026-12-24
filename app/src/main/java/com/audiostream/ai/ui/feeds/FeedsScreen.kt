package com.audiostream.ai.ui.feeds

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.audiostream.ai.data.local.entity.FeedSourceEntity
import com.audiostream.ai.data.remote.SearchResultKind
import com.audiostream.ai.data.remote.SearchScope
import com.audiostream.ai.data.remote.SourceSearchResult
import com.audiostream.ai.ui.theme.Indigo400
import com.audiostream.ai.ui.theme.Indigo950
import com.audiostream.ai.ui.theme.Slate400
import com.audiostream.ai.ui.theme.Slate50
import com.audiostream.ai.ui.theme.Slate800
import com.audiostream.ai.ui.theme.Slate900
import com.audiostream.ai.ui.theme.Slate950
import com.audiostream.ai.ui.theme.SponsorAmber
import com.audiostream.ai.ui.theme.SuccessEmerald

@Composable
fun FeedsScreen(
    state: FeedsUiState,
    onAddSource: (String) -> Unit,
    onImportOpml: (java.io.InputStream) -> Unit,
    onRefreshAll: () -> Unit,
    onDeleteFeed: (FeedSourceEntity) -> Unit,
    onUpdateShowDefaults: (String, Float?, Int, Int) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onSearchScopeSelected: (SearchScope) -> Unit,
    onExecuteSearch: () -> Unit,
    onClearSearch: () -> Unit,
    onSubscribeResult: (SourceSearchResult) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var showAddDialog by remember { mutableStateOf(false) }
    var editingFeed by remember { mutableStateOf<FeedSourceEntity?>(null) }

    val opmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            context.contentResolver.openInputStream(uri)?.let { stream ->
                onImportOpml(stream)
            }
        }
    }

    val showingSearchResults = state.isSearching || (state.hasSearched && state.searchQuery.isNotBlank())

    Scaffold(
        modifier = modifier,
        containerColor = Slate950,
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddDialog = true },
                containerColor = Indigo400,
                contentColor = Slate950
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Add source by URL")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Sources", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        text = "Search podcasts & YouTube or paste a URL",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                IconButton(onClick = onRefreshAll, modifier = Modifier.size(48.dp)) {
                    if (state.isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Sync all", tint = Slate50)
                    }
                }
            }

            // In-app Podcast & YouTube search bar
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = onSearchQueryChanged,
                placeholder = { Text("Search podcasts or YouTube channels...") },
                singleLine = true,
                leadingIcon = {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = Slate400)
                },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    keyboardController?.hide()
                                    onExecuteSearch()
                                }
                            ) {
                                Icon(Icons.Rounded.Search, contentDescription = "Run search", tint = Indigo400)
                            }
                            IconButton(
                                onClick = {
                                    keyboardController?.hide()
                                    onClearSearch()
                                }
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear search", tint = Slate400)
                            }
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        keyboardController?.hide()
                        onExecuteSearch()
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            )

            // Search scope filter chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SearchScope.entries.forEach { scope ->
                    FilterChip(
                        selected = state.searchScope == scope,
                        onClick = { onSearchScopeSelected(scope) },
                        label = { Text(scope.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Indigo950,
                            selectedLabelColor = Indigo400
                        )
                    )
                }
            }

            if (!state.statusMessage.isNullOrBlank()) {
                Text(
                    text = state.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = Indigo400,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            if (showingSearchResults) {
                when {
                    state.isSearching -> {
                        Box(
                            modifier = Modifier.fillMaxSize().padding(32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(color = Indigo400)
                                Spacer(modifier = Modifier.height(12.dp))
                                Text("Searching ${state.searchScope.label}...", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    state.searchResults.isEmpty() -> {
                        Box(
                            modifier = Modifier.fillMaxSize().padding(32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = null,
                                    tint = Slate400,
                                    modifier = Modifier.size(44.dp)
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Text("No matches found", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Try a different query or switch the filter chip above",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                    else -> {
                        LazyColumn(
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 8.dp,
                                bottom = 120.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(state.searchResults, key = { it.id }) { result ->
                                SearchResultCard(
                                    result = result,
                                    isSubscribing = result.url in state.subscribingUrls,
                                    isSubscribed = result.url in state.subscribedUrls,
                                    onSubscribe = { onSubscribeResult(result) }
                                )
                            }
                        }
                    }
                }
            } else {
                OutlinedButton(
                    onClick = { opmlLauncher.launch(arrayOf("text/xml", "application/xml", "*/*")) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Import OPML Backup")
                }

                if (state.feeds.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Rounded.RssFeed,
                                contentDescription = null,
                                tint = Slate400,
                                modifier = Modifier.size(48.dp)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text("No sources yet", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Search above or tap + to add an RSS feed or YouTube URL",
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
                            bottom = 120.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(state.feeds, key = { it.id }) { feed ->
                            FeedSourceCard(
                                feed = feed,
                                onEditDefaults = { editingFeed = feed },
                                onDelete = { onDeleteFeed(feed) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        var urlInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            containerColor = Slate900,
            title = { Text("Add Audio Source") },
            text = {
                Column {
                    Text(
                        text = "Paste a Podcast RSS feed URL, YouTube channel, playlist, or video URL.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        label = { Text("Feed or YouTube URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onAddSource(urlInput)
                        showAddDialog = false
                    },
                    enabled = urlInput.isNotBlank()
                ) {
                    Text("Add")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    editingFeed?.let { feed ->
        ShowDefaultsDialog(
            feed = feed,
            onDismiss = { editingFeed = null },
            onSave = { speed, introSec, outroSec ->
                onUpdateShowDefaults(feed.id, speed, introSec, outroSec)
                editingFeed = null
            }
        )
    }
}

@Composable
private fun SearchResultCard(
    result: SourceSearchResult,
    isSubscribing: Boolean,
    isSubscribed: Boolean,
    onSubscribe: () -> Unit
) {
    val isYouTube = result.kind != SearchResultKind.PODCAST
    val badgeColor = if (isYouTube) SponsorAmber else Indigo400
    val kindLabel = when (result.kind) {
        SearchResultKind.PODCAST -> "Podcast"
        SearchResultKind.YOUTUBE_CHANNEL -> "YouTube Channel"
        SearchResultKind.YOUTUBE_VIDEO -> "YouTube Video"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Slate900)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Slate800),
            contentAlignment = Alignment.Center
        ) {
            if (!result.artworkUrl.isNullOrBlank()) {
                AsyncImage(
                    model = result.artworkUrl,
                    contentDescription = result.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(52.dp)
                )
            } else {
                Icon(
                    imageVector = if (isYouTube) Icons.Rounded.VideoLibrary else Icons.Rounded.Podcasts,
                    contentDescription = null,
                    tint = badgeColor
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = result.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = result.subtitle,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = kindLabel,
                style = MaterialTheme.typography.bodySmall,
                color = badgeColor
            )
        }
        when {
            isSubscribing -> {
                Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }
            isSubscribed -> {
                Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "Subscribed",
                        tint = SuccessEmerald
                    )
                }
            }
            else -> {
                IconButton(onClick = onSubscribe, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Subscribe or add",
                        tint = Indigo400
                    )
                }
            }
        }
    }
}

@Composable
private fun ShowDefaultsDialog(
    feed: FeedSourceEntity,
    onDismiss: () -> Unit,
    onSave: (Float?, Int, Int) -> Unit
) {
    var selectedSpeed by remember { mutableStateOf(feed.playbackSpeed) }
    var introText by remember { mutableStateOf(if (feed.introSkipSec > 0) feed.introSkipSec.toString() else "") }
    var outroText by remember { mutableStateOf(if (feed.outroSkipSec > 0) feed.outroSkipSec.toString() else "") }
    val speeds = listOf<Float?>(null, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Slate900,
        title = { Text("Show Defaults") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(feed.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Default Playback Speed", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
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
                        outroText.toIntOrNull() ?: 0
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

@Composable
private fun FeedSourceCard(
    feed: FeedSourceEntity,
    onEditDefaults: () -> Unit,
    onDelete: () -> Unit
) {
    val isYouTube = feed.type != FeedSourceEntity.TYPE_PODCAST_RSS
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Slate900)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Slate800),
            contentAlignment = Alignment.Center
        ) {
            if (!feed.artworkUrl.isNullOrBlank()) {
                AsyncImage(
                    model = feed.artworkUrl,
                    contentDescription = feed.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(48.dp)
                )
            } else {
                Icon(
                    imageVector = if (isYouTube) Icons.Rounded.VideoLibrary else Icons.Rounded.Podcasts,
                    contentDescription = null,
                    tint = if (isYouTube) SponsorAmber else Indigo400
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = feed.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = when (feed.type) {
                    FeedSourceEntity.TYPE_YOUTUBE_CHANNEL -> "YouTube Channel"
                    FeedSourceEntity.TYPE_YOUTUBE_PLAYLIST -> "YouTube Playlist / Saved"
                    else -> "Podcast RSS"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (isYouTube) SponsorAmber else Indigo400
            )
        }
        IconButton(onClick = onEditDefaults, modifier = Modifier.size(48.dp)) {
            Icon(
                imageVector = Icons.Rounded.Tune,
                contentDescription = "Show defaults",
                tint = Slate400
            )
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(48.dp)) {
            Icon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = "Remove source",
                tint = Slate400
            )
        }
    }
}
