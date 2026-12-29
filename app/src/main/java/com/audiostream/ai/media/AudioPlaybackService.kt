package com.audiostream.ai.media

import android.app.PendingIntent
import android.content.Intent
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.content.IntentCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import com.audiostream.ai.AudioStreamApplication
import com.audiostream.ai.data.local.entity.MediaItemEntity
import com.audiostream.ai.data.remote.YouTubeLazyUri
import com.audiostream.ai.media.MediaTreeProvider.Companion.toMedia3Item
import com.audiostream.ai.ui.MainActivity
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.util.Collections

@OptIn(UnstableApi::class)
class AudioPlaybackService : MediaLibraryService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val syncedSponsorBlockIds: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    private var player: ExoPlayer? = null
    private var sessionPlayer: SeekSkipForwardingPlayer? = null
    private var mediaLibrarySession: MediaLibrarySession? = null
    private var autoSkipController: AutoSkipController? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var lastActiveMediaId: String? = null
    private lateinit var mediaTreeProvider: MediaTreeProvider

    override fun onCreate() {
        super.onCreate()
        val container = (application as AudioStreamApplication).container
        mediaTreeProvider = MediaTreeProvider(container.database)

        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .setUsage(C.USAGE_MEDIA)
            .build()

        val okHttpFactory = OkHttpDataSource.Factory(container.okHttpClient)
            .setUserAgent("Mozilla/5.0 (Linux; Android 16) AudioStreamAI/1.0")
        val baseDataSourceFactory = DefaultDataSource.Factory(this, okHttpFactory)
        val resolvingDataSourceFactory = ResolvingDataSource.Factory(baseDataSourceFactory) { dataSpec ->
            val target = YouTubeLazyUri.parse(dataSpec.uri.toString())
            if (target != null) {
                val resolvedUrl = try {
                    runBlocking(Dispatchers.IO) {
                        if (target.preferVideo) {
                            container.youTubeRepository.resolveVideoStreamUrlCached(
                                videoId = target.videoId,
                                videoUrl = target.videoUrl
                            )
                        } else {
                            container.youTubeRepository.resolveAudioStreamUrlCached(
                                videoId = target.videoId,
                                videoUrl = target.videoUrl
                            )
                        }
                    }
                } catch (e: Exception) {
                    val modeLabel = if (target.preferVideo) "video" else "audio"
                    throw IOException("Failed to resolve YouTube $modeLabel stream for ${target.videoId}", e)
                }
                dataSpec.withUri(Uri.parse(resolvedUrl))
            } else {
                dataSpec
            }
        }

        val defaultMediaSourceFactory = DefaultMediaSourceFactory(resolvingDataSourceFactory)
        val directMediaSourceFactory = DefaultMediaSourceFactory(baseDataSourceFactory)
        val youtubeVideoAwareFactory = object : MediaSource.Factory {
            override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory {
                defaultMediaSourceFactory.setDrmSessionManagerProvider(drmSessionManagerProvider)
                directMediaSourceFactory.setDrmSessionManagerProvider(drmSessionManagerProvider)
                return this
            }

            override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory {
                defaultMediaSourceFactory.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
                directMediaSourceFactory.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
                return this
            }

            override fun getSupportedTypes(): IntArray = defaultMediaSourceFactory.supportedTypes

            override fun createMediaSource(mediaItem: MediaItem): MediaSource {
                val rawUri = mediaItem.localConfiguration?.uri?.toString()
                val target = rawUri?.let { YouTubeLazyUri.parse(it) }
                if (target != null && target.preferVideo) {
                    val resolved = container.youTubeRepository.getCachedVideoPlayback(target.videoId)
                        ?: runCatching {
                            runBlocking(Dispatchers.IO) {
                                container.youTubeRepository.resolveVideoPlaybackCached(
                                    videoId = target.videoId,
                                    videoUrl = target.videoUrl
                                )
                            }
                        }.getOrNull()
                    if (resolved != null) {
                        val videoItem = mediaItem.buildUpon()
                            .setUri(Uri.parse(resolved.videoUrl))
                            .build()
                        val videoSource = directMediaSourceFactory.createMediaSource(videoItem)
                        if (!resolved.audioUrl.isNullOrBlank()) {
                            val audioItem = MediaItem.fromUri(Uri.parse(resolved.audioUrl))
                            val audioSource = directMediaSourceFactory.createMediaSource(audioItem)
                            return MergingMediaSource(
                                /* adjustPeriodTimeOffsets = */ true,
                                videoSource,
                                audioSource
                            )
                        }
                        return videoSource
                    }
                }
                return defaultMediaSourceFactory.createMediaSource(mediaItem)
            }
        }

        val exoPlayer = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(SEEK_BACK_INCREMENT_MS)
            .setSeekForwardIncrementMs(SEEK_FORWARD_INCREMENT_MS)
            .setMediaSourceFactory(youtubeVideoAwareFactory)
            .build()

        player = exoPlayer
        _activePlayer.value = exoPlayer

        val forwardingPlayer = SeekSkipForwardingPlayer(
            wrappedPlayer = exoPlayer,
            seekBackMsProvider = { container.preferences.seekBackSec.value * 1_000L },
            seekForwardMsProvider = { container.preferences.seekForwardSec.value * 1_000L },
            onManualSkip = { container.playbackEventBus.recordManualScrub() }
        )
        sessionPlayer = forwardingPlayer

        // Live Skip Silence preference binding
        serviceScope.launch {
            container.preferences.skipSilenceEnabled.collect { enabled ->
                exoPlayer.skipSilenceEnabled = enabled
            }
        }

        // Live Voice Boost (LoudnessEnhancer) preference binding
        serviceScope.launch {
            container.preferences.voiceBoostEnabled.collect { enabled ->
                applyVoiceBoost(exoPlayer.audioSessionId, enabled)
            }
        }

        val skipController = AutoSkipController(
            player = exoPlayer,
            repository = container.repository,
            preferences = container.preferences,
            eventBus = container.playbackEventBus,
            scope = serviceScope
        )
        autoSkipController = skipController
        skipController.start()

        exoPlayer.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                applyVoiceBoost(audioSessionId, container.preferences.voiceBoostEnabled.value)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val mediaId = mediaItem?.mediaId
                val previousId = lastActiveMediaId
                lastActiveMediaId = mediaId

                if (previousId != null && previousId != mediaId) {
                    serviceScope.launch(Dispatchers.IO) {
                        container.repository.cleanupFinishedDownloadIfNeeded(previousId)
                    }
                }

                skipController.onMediaItemChanged(mediaId)
                syncSponsorBlockAsync(container, mediaId)

                if (mediaId != null) {
                    serviceScope.launch {
                        val entity = container.repository.getMediaItem(mediaId) ?: return@launch
                        val source = container.repository.getFeedSource(entity.sourceId) ?: return@launch
                        source.playbackSpeed?.let { speed ->
                            exoPlayer.setPlaybackSpeed(speed.coerceIn(0.75f, 2.5f))
                        }
                        if (
                            source.introSkipSec > 0 &&
                            entity.lastPositionMs < source.introSkipSec * 1_000L &&
                            exoPlayer.currentPosition < source.introSkipSec * 1_000L
                        ) {
                            exoPlayer.seekTo(source.introSkipSec * 1_000L)
                        }
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    val mediaId = exoPlayer.currentMediaItem?.mediaId
                    skipController.onMediaItemChanged(mediaId)
                    syncSponsorBlockAsync(container, mediaId)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    val nextIndex = exoPlayer.nextMediaItemIndex
                    if (nextIndex != C.INDEX_UNSET) {
                        val nextMediaId = exoPlayer.getMediaItemAt(nextIndex).mediaId
                        serviceScope.launch(Dispatchers.IO) {
                            val nextEntity = container.repository.getMediaItem(nextMediaId) ?: return@launch
                            container.repository.prewarmYouTubeStream(nextEntity)
                        }
                    }
                } else if (playbackState == Player.STATE_ENDED) {
                    val finishedId = exoPlayer.currentMediaItem?.mediaId
                    if (finishedId != null) {
                        serviceScope.launch(Dispatchers.IO) {
                            container.repository.markPlayed(finishedId, isPlayed = true)
                        }
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val currentId = exoPlayer.currentMediaItem?.mediaId ?: return
                container.youTubeRepository.invalidateCachedStreamUrl(currentId)
            }
        })

        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        mediaLibrarySession = MediaLibrarySession.Builder(
            this,
            forwardingPlayer,
            LibrarySessionCallback(container, mediaTreeProvider)
        )
            .setSessionActivity(sessionActivityPendingIntent)
            .build()
    }

    private fun applyVoiceBoost(audioSessionId: Int, enabled: Boolean) {
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId == 0) return
        runCatching {
            if (loudnessEnhancer == null) {
                loudnessEnhancer = LoudnessEnhancer(audioSessionId).apply {
                    setTargetGain(VOICE_BOOST_GAIN_MB)
                }
            }
            loudnessEnhancer?.enabled = enabled
        }
    }

    private fun releaseVoiceBoost() {
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
    }

    private fun syncSponsorBlockAsync(container: com.audiostream.ai.AppContainer, mediaId: String?) {
        if (mediaId.isNullOrBlank()) return
        if (!syncedSponsorBlockIds.add(mediaId)) return
        serviceScope.launch(Dispatchers.IO) {
            val entity = container.repository.getMediaItem(mediaId) ?: return@launch
            if (entity.type == MediaItemEntity.TYPE_YOUTUBE) {
                runCatching { container.repository.syncSponsorBlockForVideo(mediaId) }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaLibrarySession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val currentPlayer = player
        if (currentPlayer == null || !currentPlayer.playWhenReady || currentPlayer.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        autoSkipController?.stop()
        releaseVoiceBoost()
        _activePlayer.value = null
        mediaLibrarySession?.release()
        mediaLibrarySession = null
        sessionPlayer = null
        player?.release()
        player = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private inner class LibrarySessionCallback(
        private val container: com.audiostream.ai.AppContainer,
        private val treeProvider: MediaTreeProvider
    ) : MediaLibrarySession.Callback {

        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent
        ): Boolean {
            val keyEvent = IntentCompat.getParcelableExtra(
                intent,
                Intent.EXTRA_KEY_EVENT,
                KeyEvent::class.java
            ) ?: return super.onMediaButtonEvent(session, controllerInfo, intent)

            val action = SteeringWheelSkipMapper.mapMediaKeyCode(keyEvent.keyCode)
            if (action == SkipSeekAction.DEFAULT) {
                return super.onMediaButtonEvent(session, controllerInfo, intent)
            }

            if (keyEvent.action == KeyEvent.ACTION_DOWN) {
                val sp = sessionPlayer
                if (sp != null) {
                    sp.seekByIncrement(forward = action == SkipSeekAction.SEEK_FORWARD)
                } else {
                    container.playbackEventBus.recordManualScrub()
                    when (action) {
                        SkipSeekAction.SEEK_FORWARD -> player?.seekForward()
                        SkipSeekAction.SEEK_BACK -> player?.seekBack()
                        SkipSeekAction.DEFAULT -> Unit
                    }
                }
            }
            return true
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            return Futures.immediateFuture(LibraryResult.ofItem(treeProvider.getRootItem(), params))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            return serviceScope.future(Dispatchers.IO) {
                val children = treeProvider.getChildren(parentId)
                val safePageSize = if (pageSize <= 0) children.size.coerceAtLeast(1) else pageSize
                val fromIndex = (page * safePageSize).coerceAtMost(children.size)
                val toIndex = ((page + 1) * safePageSize).coerceAtMost(children.size)
                val pageItems = if (fromIndex < toIndex) children.subList(fromIndex, toIndex) else emptyList()
                LibraryResult.ofItemList(ImmutableList.copyOf(pageItems), params)
            }
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> {
            return serviceScope.future(Dispatchers.IO) {
                val item = treeProvider.getItem(mediaId)
                if (item != null) {
                    LibraryResult.ofItem(item, null)
                } else {
                    LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
                }
            }
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> {
            return serviceScope.future(Dispatchers.IO) {
                mediaItems.mapNotNull { requested ->
                    val requestedUri = requested.requestMetadata.mediaUri ?: requested.localConfiguration?.uri
                    val entity = container.repository.getMediaItem(requested.mediaId)
                    if (entity != null) {
                        val explicitTarget = requestedUri?.toString()?.let { YouTubeLazyUri.parse(it) }
                        val preferVideo = if (entity.type == MediaItemEntity.TYPE_YOUTUBE) {
                            explicitTarget?.preferVideo
                                ?: (container.repository.getFeedSource(entity.sourceId)?.preferVideo == true)
                        } else {
                            false
                        }
                        if (entity.type == MediaItemEntity.TYPE_YOUTUBE && preferVideo) {
                            runCatching {
                                container.youTubeRepository.resolveVideoPlaybackCached(
                                    videoId = entity.id,
                                    videoUrl = entity.remoteUrl
                                )
                            }
                        }
                        val lazyOrDirectUri = container.repository.buildPlaybackUri(
                            item = entity,
                            preferVideo = preferVideo
                        )
                        entity.toMedia3Item(lazyOrDirectUri)
                    } else if (requestedUri != null) {
                        requested.buildUpon().setUri(requestedUri).build()
                    } else {
                        null
                    }
                }.toMutableList()
            }
        }
    }

    companion object {
        const val SEEK_BACK_INCREMENT_MS = 15_000L
        const val SEEK_FORWARD_INCREMENT_MS = 30_000L
        const val VOICE_BOOST_GAIN_MB = 750 // +7.5 dB speech clarity boost

        private val _activePlayer = MutableStateFlow<Player?>(null)
        val activePlayer: StateFlow<Player?> = _activePlayer.asStateFlow()
    }
}
