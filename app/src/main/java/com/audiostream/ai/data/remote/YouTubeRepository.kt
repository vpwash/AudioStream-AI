package com.audiostream.ai.data.remote

import com.audiostream.ai.data.local.entity.FeedSourceEntity
import com.audiostream.ai.data.local.entity.MediaItemEntity
import com.audiostream.ai.ui.home.QueueOrganizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.VideoStream
import java.util.Locale
import java.util.UUID

data class ParsedYouTubeSource(
    val source: FeedSourceEntity,
    val items: List<MediaItemEntity>
)

data class ResolvedYouTubeVideo(
    val videoUrl: String,
    val audioUrl: String? = null
)

class YouTubeRepository(
    private val streamUrlCache: YouTubeStreamUrlCache = YouTubeStreamUrlCache(),
    private val okHttpClient: OkHttpClient = OkHttpClient()
) {
    private val videoPlaybackCache = java.util.concurrent.ConcurrentHashMap<String, Pair<ResolvedYouTubeVideo, Long>>()

    suspend fun resolveAudioStreamUrl(videoUrl: String): String = withContext(Dispatchers.IO) {
        val streamInfo = StreamInfo.getInfo(ServiceList.YouTube, videoUrl)
        val audioStreams = streamInfo.audioStreams
        require(audioStreams.isNotEmpty()) { "No audio-only streams found for $videoUrl" }

        val selected = selectBestAudioStream(
            streams = audioStreams,
            videoLanguage = streamInfo.languageInfo
        )
        selected.content
    }

    suspend fun resolveVideoPlayback(videoUrl: String): ResolvedYouTubeVideo = withContext(Dispatchers.IO) {
        val streamInfo = StreamInfo.getInfo(ServiceList.YouTube, videoUrl)
        val videoOnlyStreams = streamInfo.videoOnlyStreams.orEmpty().filter { it.content.isNotBlank() }
        val audioStreams = streamInfo.audioStreams.orEmpty().filter { it.content.isNotBlank() }

        // Prefer adaptive H.264/MP4 video-only (up to 720p) + original-language audio via MergingMediaSource,
        // because YouTube often omits or degrades muxed progressive streams.
        if (videoOnlyStreams.isNotEmpty() && audioStreams.isNotEmpty()) {
            val bestVideo = selectBestVideoStream(videoOnlyStreams)
            val bestAudio = selectBestAudioStream(
                streams = audioStreams,
                videoLanguage = streamInfo.languageInfo
            )
            return@withContext ResolvedYouTubeVideo(
                videoUrl = bestVideo.content,
                audioUrl = bestAudio.content
            )
        }

        val muxedStreams = streamInfo.videoStreams.orEmpty().filter { it.content.isNotBlank() }
        if (muxedStreams.isNotEmpty()) {
            return@withContext ResolvedYouTubeVideo(
                videoUrl = selectBestVideoStream(muxedStreams).content,
                audioUrl = null
            )
        }

        require(audioStreams.isNotEmpty()) { "No playable streams found for $videoUrl" }
        ResolvedYouTubeVideo(
            videoUrl = selectBestAudioStream(
                streams = audioStreams,
                videoLanguage = streamInfo.languageInfo
            ).content,
            audioUrl = null
        )
    }

    suspend fun resolveVideoStreamUrl(videoUrl: String): String =
        resolveVideoPlayback(videoUrl).videoUrl

    suspend fun resolveAudioStreamUrlCached(videoId: String, videoUrl: String): String {
        return streamUrlCache.getOrResolve(videoId) {
            resolveAudioStreamUrl(videoUrl)
        }
    }

    suspend fun resolveVideoPlaybackCached(videoId: String, videoUrl: String): ResolvedYouTubeVideo {
        val now = System.currentTimeMillis()
        val cached = videoPlaybackCache[videoId]
        if (cached != null && now < cached.second) {
            return cached.first
        }
        val resolved = resolveVideoPlayback(videoUrl)
        videoPlaybackCache[videoId] = resolved to (now + YouTubeStreamUrlCache.DEFAULT_TTL_MS)
        return resolved
    }

    fun getCachedVideoPlayback(videoId: String): ResolvedYouTubeVideo? {
        val cached = videoPlaybackCache[videoId] ?: return null
        if (System.currentTimeMillis() >= cached.second) {
            videoPlaybackCache.remove(videoId)
            return null
        }
        return cached.first
    }

    suspend fun resolveVideoStreamUrlCached(videoId: String, videoUrl: String): String {
        return resolveVideoPlaybackCached(videoId, videoUrl).videoUrl
    }

    fun invalidateCachedStreamUrl(videoId: String) {
        streamUrlCache.invalidate(videoId)
        streamUrlCache.invalidate("$videoId:video")
        videoPlaybackCache.remove(videoId)
    }

    internal fun selectBestVideoStream(streams: List<VideoStream>): VideoStream {
        require(streams.isNotEmpty()) { "Video streams list must not be empty" }
        // Prefer H.264 (avc1) in MP4 for universal hardware decoding on Android, then any MP4, then any stream
        val h264Mp4 = streams.filter {
            it.format?.mimeType?.equals("video/mp4", ignoreCase = true) == true &&
                (it.codec?.startsWith("avc1", ignoreCase = true) == true || it.codec.isNullOrBlank())
        }
        val mp4Streams = streams.filter { it.format?.mimeType?.equals("video/mp4", ignoreCase = true) == true }
        val pool = h264Mp4.ifEmpty { mp4Streams.ifEmpty { streams } }

        // Prefer <= 720p for crisp mobile playback without excessive bandwidth
        val underOrAt720 = pool.filter { parseResolutionHeight(it.resolution) in 1..720 }
        val targetPool = underOrAt720.ifEmpty { pool }
        return targetPool.maxBy { parseResolutionHeight(it.resolution) }
    }

    private fun parseResolutionHeight(resolution: String?): Int {
        if (resolution.isNullOrBlank()) return 0
        return resolution.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
    }

    suspend fun searchChannels(query: String): List<SourceSearchResult> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val handler = ServiceList.YouTube.searchQHFactory.fromQuery(
            trimmed,
            listOf(YoutubeSearchQueryHandlerFactory.CHANNELS),
            ""
        )
        val searchInfo = SearchInfo.getInfo(ServiceList.YouTube, handler)
        searchInfo.relatedItems
            .filterIsInstance<ChannelInfoItem>()
            .map { item ->
                SourceSearchResult(
                    id = "yt_ch_${item.url}",
                    title = item.name.ifBlank { "YouTube Channel" },
                    subtitle = formatSubscriberCount(item.subscriberCount),
                    url = item.url,
                    artworkUrl = item.thumbnails.maxByOrNull { it.width }?.url,
                    kind = SearchResultKind.YOUTUBE_CHANNEL
                )
            }
    }

    suspend fun searchVideos(query: String): List<SourceSearchResult> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val handler = ServiceList.YouTube.searchQHFactory.fromQuery(
            trimmed,
            listOf(YoutubeSearchQueryHandlerFactory.VIDEOS),
            ""
        )
        val searchInfo = SearchInfo.getInfo(ServiceList.YouTube, handler)
        searchInfo.relatedItems
            .filterIsInstance<StreamInfoItem>()
            .map { item ->
                SourceSearchResult(
                    id = "yt_vid_${extractVideoId(item.url) ?: item.url.hashCode()}",
                    title = item.name.ifBlank { "YouTube Video" },
                    subtitle = item.uploaderName?.takeIf { it.isNotBlank() } ?: "YouTube Video",
                    url = item.url,
                    artworkUrl = item.thumbnails.maxByOrNull { it.width }?.url,
                    kind = SearchResultKind.YOUTUBE_VIDEO
                )
            }
    }

    suspend fun fetchFromUrl(url: String): ParsedYouTubeSource = withContext(Dispatchers.IO) {
        val normalized = url.trim()
        when {
            normalized.contains("watch?v=") || normalized.contains("youtu.be/") || normalized.contains("/shorts/") -> {
                fetchSingleVideo(normalized)
            }
            normalized.contains("list=") -> {
                fetchPlaylist(normalized)
            }
            else -> {
                fetchChannel(normalized)
            }
        }
    }

    /**
     * Refreshes an existing subscribed YouTube channel or playlist.
     * Uses YouTube's official Atom XML feed first (fast, exact publish timestamps,
     * immune to Innertube/ReCaptcha rate limits), falling back to NewPipeExtractor.
     */
    suspend fun refreshSource(existing: FeedSourceEntity): ParsedYouTubeSource = withContext(Dispatchers.IO) {
        val atomUrl = buildAtomFeedUrl(existing.id, existing.url)
        if (atomUrl != null) {
            val atomResult = runCatching {
                val request = Request.Builder()
                    .url(atomUrl)
                    .header("User-Agent", "AudioStreamAI/1.0 (Android)")
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("YouTube Atom feed returned HTTP ${response.code}")
                    }
                    val body = response.body ?: throw IllegalStateException("Empty YouTube Atom feed")
                    body.byteStream().use { stream ->
                        YouTubeAtomFeedParser.parse(
                            inputStream = stream,
                            sourceId = existing.id,
                            sourceType = existing.type,
                            sourceUrl = existing.url,
                            fallbackArtworkUrl = existing.artworkUrl
                        )
                    }
                }
            }.getOrNull()

            if (atomResult != null && atomResult.items.isNotEmpty()) {
                return@withContext atomResult
            }
        }

        fetchFromUrl(existing.url)
    }

    internal fun buildAtomFeedUrl(sourceId: String, sourceUrl: String): String? {
        val channelId = extractChannelId(sourceId, sourceUrl)
        if (channelId != null) {
            return "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId"
        }
        val playlistId = extractPlaylistId(sourceId, sourceUrl)
        if (playlistId != null) {
            return "https://www.youtube.com/feeds/videos.xml?playlist_id=$playlistId"
        }
        return null
    }

    private fun extractChannelId(sourceId: String, sourceUrl: String): String? {
        if (sourceId.startsWith("yt_ch_")) {
            val candidate = sourceId.removePrefix("yt_ch_")
            if (candidate.startsWith("UC") && candidate.length >= 20) return candidate
        }
        val match = Regex("""/channel/(UC[a-zA-Z0-9_-]{18,})""").find(sourceUrl)
        return match?.groupValues?.getOrNull(1)
    }

    private fun extractPlaylistId(sourceId: String, sourceUrl: String): String? {
        if (sourceId.startsWith("yt_pl_")) {
            val candidate = sourceId.removePrefix("yt_pl_")
            if (candidate.isNotBlank()) return candidate
        }
        val match = Regex("""[?&]list=([a-zA-Z0-9_-]+)""").find(sourceUrl)
        return match?.groupValues?.getOrNull(1)
    }

    private fun fetchSingleVideo(videoUrl: String): ParsedYouTubeSource {
        val info = StreamInfo.getInfo(ServiceList.YouTube, videoUrl)
        val videoId = info.id.ifBlank { UUID.nameUUIDFromBytes(videoUrl.toByteArray()).toString() }
        val sourceId = SINGLE_VIDEOS_SOURCE_ID
        val thumbnailUrl = info.thumbnails.maxByOrNull { it.width }?.url

        val source = FeedSourceEntity(
            id = sourceId,
            type = FeedSourceEntity.TYPE_YOUTUBE_PLAYLIST,
            title = "Saved YouTube Audio",
            url = "https://www.youtube.com",
            artworkUrl = thumbnailUrl,
            lastSyncedAt = System.currentTimeMillis()
        )
        val item = MediaItemEntity(
            id = videoId,
            sourceId = sourceId,
            type = MediaItemEntity.TYPE_YOUTUBE,
            title = info.name.ifBlank { "YouTube Video" },
            author = info.uploaderName.ifBlank { "YouTube" },
            artworkUrl = thumbnailUrl,
            durationMs = (info.duration * 1000L).coerceAtLeast(0L),
            publishedAt = info.uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli()
                ?: System.currentTimeMillis(),
            remoteUrl = info.url.ifBlank { videoUrl }
        )
        return ParsedYouTubeSource(source = source, items = listOf(item))
    }

    private fun fetchPlaylist(playlistUrl: String): ParsedYouTubeSource {
        val info = PlaylistInfo.getInfo(ServiceList.YouTube, playlistUrl)
        val sourceId = "yt_pl_${info.id}"
        val artwork = info.thumbnails.maxByOrNull { it.width }?.url

        val source = FeedSourceEntity(
            id = sourceId,
            type = FeedSourceEntity.TYPE_YOUTUBE_PLAYLIST,
            title = info.name.ifBlank { "YouTube Playlist" },
            url = info.url.ifBlank { playlistUrl },
            artworkUrl = artwork,
            lastSyncedAt = System.currentTimeMillis()
        )
        val streamItems = info.relatedItems.filterIsInstance<StreamInfoItem>().toMutableList()
        var nextPage = info.nextPage
        var pageCount = 1
        while (nextPage != null && pageCount < MAX_FETCH_PAGES) {
            try {
                val more = PlaylistInfo.getMoreItems(ServiceList.YouTube, info.url, nextPage)
                streamItems += more.items
                nextPage = more.nextPage
                pageCount++
            } catch (_: Exception) {
                break
            }
        }
        val items = streamItems
            .map { it.toMediaItem(sourceId, info.uploaderName) }
            .sortedByDescending { it.publishedAt }
        return ParsedYouTubeSource(source = source, items = items)
    }

    private fun fetchChannel(channelUrl: String): ParsedYouTubeSource {
        val info = ChannelInfo.getInfo(ServiceList.YouTube, channelUrl)
        val sourceId = "yt_ch_${info.id}"
        val artwork = info.avatars.maxByOrNull { it.width }?.url
            ?: info.banners.maxByOrNull { it.width }?.url

        val source = FeedSourceEntity(
            id = sourceId,
            type = FeedSourceEntity.TYPE_YOUTUBE_CHANNEL,
            title = info.name.ifBlank { "YouTube Channel" },
            url = info.url.ifBlank { channelUrl },
            artworkUrl = artwork,
            lastSyncedAt = System.currentTimeMillis()
        )

        val tabs = info.tabs
        val streamItems = mutableListOf<StreamInfoItem>()
        for (tab in tabs) {
            try {
                val tabInfo = org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo.getInfo(
                    ServiceList.YouTube,
                    tab
                )
                streamItems += tabInfo.relatedItems.filterIsInstance<StreamInfoItem>()
                if (streamItems.isNotEmpty()) {
                    var nextPage = tabInfo.nextPage
                    var pageCount = 1
                    while (nextPage != null && pageCount < MAX_FETCH_PAGES) {
                        try {
                            val more = org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo.getMoreItems(
                                ServiceList.YouTube,
                                tab,
                                nextPage
                            )
                            streamItems += more.items.filterIsInstance<StreamInfoItem>()
                            nextPage = more.nextPage
                            pageCount++
                        } catch (_: Exception) {
                            break
                        }
                    }
                    break
                }
            } catch (_: Exception) {
                // Skip non-video tabs (e.g., About, Community)
            }
        }

        val items = streamItems
            .map { it.toMediaItem(sourceId, info.name) }
            .sortedByDescending { it.publishedAt }
        return ParsedYouTubeSource(source = source, items = items)
    }

    private fun StreamInfoItem.toMediaItem(sourceId: String, fallbackAuthor: String): MediaItemEntity {
        val videoId = extractVideoId(url) ?: UUID.nameUUIDFromBytes(url.toByteArray()).toString()
        val thumb = thumbnails.maxByOrNull { it.width }?.url
        val pubMillis = uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli()
            ?: System.currentTimeMillis()

        return MediaItemEntity(
            id = videoId,
            sourceId = sourceId,
            type = MediaItemEntity.TYPE_YOUTUBE,
            title = name.ifBlank { "YouTube Audio" },
            author = uploaderName?.takeIf { it.isNotBlank() } ?: fallbackAuthor.ifBlank { "YouTube" },
            artworkUrl = thumb,
            durationMs = (duration * 1000L).coerceAtLeast(0L),
            publishedAt = pubMillis,
            remoteUrl = url
        )
    }

    internal fun selectBestAudioStream(
        streams: List<AudioStream>,
        videoLanguage: Locale? = null,
        preferredLocale: Locale = Locale.getDefault()
    ): AudioStream {
        require(streams.isNotEmpty()) { "Audio streams list must not be empty" }

        val candidates = filterOriginalAudioStreams(
            streams = streams,
            videoLanguage = videoLanguage,
            preferredLocale = preferredLocale
        )

        val preferredMimes = setOf("audio/mp4", "audio/webm")
        val inTargetBitrate = candidates.filter { stream ->
            val mime = stream.format?.mimeType?.lowercase() ?: ""
            mime in preferredMimes && stream.averageBitrate in 128..160
        }
        if (inTargetBitrate.isNotEmpty()) {
            return inTargetBitrate.firstOrNull { it.format?.mimeType?.equals("audio/mp4", true) == true }
                ?: inTargetBitrate.maxBy { it.averageBitrate }
        }
        val preferred = candidates.filter { stream ->
            val mime = stream.format?.mimeType?.lowercase() ?: ""
            mime in preferredMimes
        }
        if (preferred.isNotEmpty()) {
            return preferred.minByOrNull { kotlin.math.abs(it.averageBitrate - 144) } ?: preferred.first()
        }
        return candidates.maxBy { it.averageBitrate }
    }

    private fun filterOriginalAudioStreams(
        streams: List<AudioStream>,
        videoLanguage: Locale?,
        preferredLocale: Locale
    ): List<AudioStream> {
        // 1. Prefer explicitly marked ORIGINAL tracks (YouTube multi-language / auto-dubbed videos).
        val explicitOriginal = streams.filter { it.audioTrackType == AudioTrackType.ORIGINAL }
        if (explicitOriginal.isNotEmpty()) {
            return preferNonDrc(explicitOriginal)
        }

        // 2. Exclude explicitly dubbed, descriptive, secondary, or auto-generated tracks.
        val nonDubbed = streams.filter { stream ->
            val type = stream.audioTrackType
            val isExcludedType = type == AudioTrackType.DUBBED ||
                type == AudioTrackType.DESCRIPTIVE ||
                type == AudioTrackType.SECONDARY
            val isAutoDubbed = stream.itagItem?.isAutoGenerated == true
            val nameIndicatesDub = stream.audioTrackName?.contains("dubbed", ignoreCase = true) == true
            !isExcludedType && !isAutoDubbed && !nameIndicatesDub
        }
        val pool = nonDubbed.ifEmpty { streams }

        // 3. Check track name / track id heuristics for original audio (e.g. YouTube ".4" original id).
        val namedOriginal = pool.filter { stream ->
            stream.audioTrackName?.contains("original", ignoreCase = true) == true ||
                stream.audioTrackId?.endsWith(".4") == true
        }
        if (namedOriginal.isNotEmpty()) {
            return preferNonDrc(namedOriginal)
        }

        // 4. If multiple languages remain without an explicit ORIGINAL tag, match video language,
        //    then device locale, then untagged streams.
        val distinctLanguages = pool
            .mapNotNull { it.audioLocale?.language?.takeIf(String::isNotBlank)?.lowercase(Locale.ROOT) }
            .toSet()
        if (distinctLanguages.size > 1) {
            val videoLang = videoLanguage?.language?.takeIf(String::isNotBlank)
            if (videoLang != null) {
                val matchingVideoLang = pool.filter {
                    it.audioLocale?.language.equals(videoLang, ignoreCase = true)
                }
                if (matchingVideoLang.isNotEmpty()) return preferNonDrc(matchingVideoLang)
            }

            val preferredLang = preferredLocale.language.takeIf(String::isNotBlank)
            if (preferredLang != null) {
                val matchingPreferredLang = pool.filter {
                    it.audioLocale?.language.equals(preferredLang, ignoreCase = true)
                }
                if (matchingPreferredLang.isNotEmpty()) return preferNonDrc(matchingPreferredLang)
            }

            val untagged = pool.filter { it.audioLocale == null && it.audioTrackId == null }
            if (untagged.isNotEmpty()) return preferNonDrc(untagged)
        }

        return preferNonDrc(pool)
    }

    private fun preferNonDrc(streams: List<AudioStream>): List<AudioStream> {
        val nonDrc = streams.filter { it.itagItem?.isDrc != true }
        return nonDrc.ifEmpty { streams }
    }

    companion object {
        const val SINGLE_VIDEOS_SOURCE_ID = "yt_saved_singles"
        const val MAX_FETCH_PAGES = 3

        fun formatSubscriberCount(count: Long): String {
            return when {
                count < 0L -> "YouTube Channel"
                count >= 1_000_000L -> "${"%.1f".format(Locale.US, count / 1_000_000.0)}M subscribers"
                count >= 1_000L -> "${"%.1f".format(Locale.US, count / 1_000.0)}K subscribers"
                else -> "$count subscribers"
            }
        }

        fun isYouTubeUrl(url: String): Boolean {
            val lower = url.lowercase()
            return lower.contains("youtube.com") || lower.contains("youtu.be")
        }

        fun extractVideoId(url: String): String? {
            val regexes = listOf(
                Regex("""[?&]v=([a-zA-Z0-9_-]{11})"""),
                Regex("""youtu\.be/([a-zA-Z0-9_-]{11})"""),
                Regex("""/shorts/([a-zA-Z0-9_-]{11})""")
            )
            for (regex in regexes) {
                val match = regex.find(url)
                if (match != null) return match.groupValues[1]
            }
            return null
        }
    }
}
