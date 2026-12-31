package com.audiostream.ai.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.audiostream.ai.ui.feeds.FeedsScreen
import com.audiostream.ai.ui.feeds.FeedsViewModel
import com.audiostream.ai.ui.home.HomeScreen
import com.audiostream.ai.ui.home.HomeViewModel
import com.audiostream.ai.ui.player.FullscreenVideoOverlay
import com.audiostream.ai.ui.player.MiniPlayer
import com.audiostream.ai.ui.player.NowPlayingSheet
import com.audiostream.ai.ui.player.PlayerViewModel
import com.audiostream.ai.ui.settings.SettingsScreen
import com.audiostream.ai.ui.settings.SettingsViewModel
import com.audiostream.ai.ui.theme.Indigo400
import com.audiostream.ai.ui.theme.Indigo950
import com.audiostream.ai.ui.theme.Slate400
import com.audiostream.ai.ui.theme.Slate50
import com.audiostream.ai.ui.theme.Slate900
import com.audiostream.ai.ui.theme.Slate950

private enum class AppDestination(
    val route: String,
    val label: String,
    val icon: ImageVector
) {
    HOME("home", "Queue", Icons.Rounded.Home),
    SOURCES("sources", "Sources", Icons.Rounded.RssFeed),
    SETTINGS("settings", "Settings", Icons.Rounded.Settings)
}

@Composable
fun AudioStreamApp(
    homeViewModel: HomeViewModel,
    feedsViewModel: FeedsViewModel,
    settingsViewModel: SettingsViewModel,
    playerViewModel: PlayerViewModel
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: AppDestination.HOME.route

    val homeState by homeViewModel.uiState.collectAsStateWithLifecycle()
    val feedsState by feedsViewModel.uiState.collectAsStateWithLifecycle()
    val settingsState by settingsViewModel.uiState.collectAsStateWithLifecycle()
    val playerState by playerViewModel.uiState.collectAsStateWithLifecycle()
    val activePlayer by playerViewModel.playerFlow.collectAsStateWithLifecycle()

    var showNowPlaying by rememberSaveable { mutableStateOf(false) }
    var isFullscreenVideo by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(playerState.isVideoMode, playerState.currentItem?.id) {
        if (!playerState.isVideoMode || playerState.currentItem == null) {
            isFullscreenVideo = false
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                homeViewModel.onAppForegrounded()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        playerViewModel.skipToasts.collect { skipEvent ->
            val durationSec = ((skipEvent.skippedToMs - skipEvent.skippedFromMs) / 1000L).coerceAtLeast(1L)
            snackbarHostState.showSnackbar("Skipped ${skipEvent.label} (${durationSec}s)")
        }
    }

    LaunchedEffect(feedsState.statusMessage) {
        val message = feedsState.statusMessage
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            feedsViewModel.clearMessage()
        }
    }

    Scaffold(
        containerColor = Slate950,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            Column {
                if (playerState.currentItem != null) {
                    MiniPlayer(
                        state = playerState,
                        onExpand = { showNowPlaying = true },
                        onTogglePlayPause = playerViewModel::togglePlayPause,
                        onForward30 = playerViewModel::forward30
                    )
                }
                NavigationBar(
                    containerColor = Slate900,
                    contentColor = Slate50
                ) {
                    AppDestination.entries.forEach { dest ->
                        val selected = currentRoute == dest.route
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                if (!selected) {
                                    navController.navigate(dest.route) {
                                        popUpTo(AppDestination.HOME.route) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            icon = { Icon(dest.icon, contentDescription = dest.label) },
                            label = { Text(dest.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Indigo400,
                                selectedTextColor = Indigo400,
                                indicatorColor = Indigo950,
                                unselectedIconColor = Slate400,
                                unselectedTextColor = Slate400
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            NavHost(
                navController = navController,
                startDestination = AppDestination.HOME.route
            ) {
                composable(AppDestination.HOME.route) {
                    HomeScreen(
                        state = homeState,
                        currentPlayingId = playerState.currentMediaId,
                        onFilterSelected = homeViewModel::selectFilter,
                        onSourceSelected = homeViewModel::selectSource,
                        onToggleHidePlayed = homeViewModel::toggleHidePlayed,
                        onCycleSortOrder = homeViewModel::cycleSortOrder,
                        onRefresh = homeViewModel::refreshFeeds,
                        onPlayItem = { item, queue -> playerViewModel.playItem(item, queue) },
                        onPlayNext = { item ->
                            homeViewModel.pinPlayNext(item)
                            playerViewModel.enqueuePlayNext(item)
                        },
                        onMoveItem = homeViewModel::moveItem,
                        onMarkPlayed = { item, played ->
                            homeViewModel.markPlayed(item, played, playerState.currentMediaId)
                        },
                        onRemoveItem = homeViewModel::removeItem,
                        onRetryTranscription = homeViewModel::retryTranscription,
                        onRescanAds = homeViewModel::rescanAdsForEpisode,
                        onDownloadItem = homeViewModel::downloadEpisode,
                        onDeleteDownload = homeViewModel::deleteDownload,
                        onProcessPendingScans = homeViewModel::processPendingAdScans,
                        onUpdateChannelSettings = homeViewModel::updateChannelSettings,
                        onToggleChannelPreferVideo = { sourceId, preferVideo ->
                            homeViewModel.setChannelPreferVideo(sourceId, preferVideo)
                            playerViewModel.onChannelVideoPreferenceChanged(sourceId, preferVideo)
                        }
                    )
                }
                composable(AppDestination.SOURCES.route) {
                    FeedsScreen(
                        state = feedsState,
                        onAddSource = feedsViewModel::addSource,
                        onImportOpml = feedsViewModel::importOpml,
                        onRefreshAll = feedsViewModel::refreshAll,
                        onDeleteFeed = feedsViewModel::deleteFeed,
                        onUpdateShowDefaults = feedsViewModel::updateShowDefaults,
                        onSearchQueryChanged = feedsViewModel::onSearchQueryChanged,
                        onSearchScopeSelected = feedsViewModel::onSearchScopeSelected,
                        onExecuteSearch = feedsViewModel::executeSearch,
                        onClearSearch = feedsViewModel::clearSearch,
                        onSubscribeResult = feedsViewModel::subscribeSearchResult
                    )
                }
                composable(AppDestination.SETTINGS.route) {
                    SettingsScreen(
                        state = settingsState,
                        onRefreshAiCore = settingsViewModel::refreshAiCoreStatus,
                        onDownloadAiCore = settingsViewModel::downloadAiCoreModel,
                        onToggleWifiOnly = settingsViewModel::setWifiOnlyDownloads,
                        onToggleAutoDownloadNewestPodcasts = settingsViewModel::setAutoDownloadNewestPodcasts,
                        onSelectDefaultAutoDownloadCount = settingsViewModel::setDefaultAutoDownloadCount,
                        onSelectDefaultDeletePolicy = settingsViewModel::setDefaultDeletePolicy,
                        onToggleAutoDeleteFinished = settingsViewModel::setAutoDeleteFinishedDownloads,
                        onSelectMaxKeptDownloads = settingsViewModel::setMaxKeptDownloadsPerFeed,
                        onToggleAutoScanForeground = settingsViewModel::setAutoScanAdsOnForeground,
                        onToggleGlobalAutoSkip = settingsViewModel::setAutoSkipGlobalEnabled,
                        onToggleSkipSilence = settingsViewModel::setSkipSilenceEnabled,
                        onToggleVoiceBoost = settingsViewModel::setVoiceBoostEnabled,
                        onSelectSeekBackSec = settingsViewModel::setSeekBackSec,
                        onSelectSeekForwardSec = settingsViewModel::setSeekForwardSec,
                        onSelectWhisperModel = settingsViewModel::selectWhisperModel,
                        onDownloadWhisperModel = settingsViewModel::downloadWhisperModel,
                        onDeleteWhisperModel = settingsViewModel::deleteWhisperModel,
                        onTranscribePending = settingsViewModel::transcribePendingDownloads,
                        onToggleSponsorCategory = settingsViewModel::toggleSponsorBlockCategory,
                        onCheckForUpdates = settingsViewModel::checkForUpdates,
                        onDownloadUpdate = settingsViewModel::downloadUpdate,
                        onInstallUpdate = settingsViewModel::installDownloadedUpdate
                    )
                }
            }
        }
    }

    if (isFullscreenVideo && playerState.isVideoMode && playerState.currentItem != null && activePlayer != null) {
        FullscreenVideoOverlay(
            state = playerState,
            player = activePlayer!!,
            onExitFullscreen = { isFullscreenVideo = false },
            onTogglePlayPause = playerViewModel::togglePlayPause,
            onStop = {
                playerViewModel.stopPlayback()
                isFullscreenVideo = false
            },
            onReplay = playerViewModel::replay15,
            onForward = playerViewModel::forward30,
            onSeek = playerViewModel::seekTo
        )
    } else if (showNowPlaying && playerState.currentItem != null) {
        NowPlayingSheet(
            state = playerState,
            player = activePlayer,
            isGeneratingInsights = homeState.generatingInsightsForId == playerState.currentMediaId,
            onDismiss = { showNowPlaying = false },
            onSeek = playerViewModel::seekTo,
            onTogglePlayPause = playerViewModel::togglePlayPause,
            onReplay15 = playerViewModel::replay15,
            onForward30 = playerViewModel::forward30,
            onSpeedSelected = playerViewModel::setPlaybackSpeed,
            onSleepTimerSelected = playerViewModel::setSleepTimerMinutes,
            onToggleAutoSkip = playerViewModel::toggleAutoSkipForCurrentTrack,
            onToggleSkipSilence = playerViewModel::toggleSkipSilence,
            onToggleVoiceBoost = playerViewModel::toggleVoiceBoost,
            onSetVideoMode = playerViewModel::setYouTubeVideoMode,
            onEnterFullscreen = { isFullscreenVideo = true },
            onGenerateInsights = homeViewModel::generateInsightsForEpisode
        )
    }
}
