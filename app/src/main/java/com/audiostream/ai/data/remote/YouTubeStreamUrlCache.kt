package com.audiostream.ai.data.remote

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

class YouTubeStreamUrlCache(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private data class CachedEntry(
        val streamUrl: String,
        val expiresAtMs: Long
    )

    private val entries = ConcurrentHashMap<String, CachedEntry>()

    fun getValid(videoId: String): String? {
        val entry = entries[videoId] ?: return null
        if (clockMs() >= entry.expiresAtMs) {
            entries.remove(videoId, entry)
            return null
        }
        return entry.streamUrl
    }

    fun put(videoId: String, streamUrl: String) {
        entries[videoId] = CachedEntry(
            streamUrl = streamUrl,
            expiresAtMs = clockMs() + ttlMs
        )
    }

    fun invalidate(videoId: String) {
        entries.remove(videoId)
    }

    suspend fun getOrResolve(videoId: String, resolver: suspend () -> String): String {
        getValid(videoId)?.let { return it }
        val resolved = resolver()
        put(videoId, resolved)
        return resolved
    }

    companion object {
        const val DEFAULT_TTL_MS = 3L * 60L * 60L * 1000L // 3 hours
    }
}

object YouTubeLazyUri {
    const val SCHEME = "audiostream-yt"

    data class Target(
        val videoId: String,
        val videoUrl: String,
        val preferVideo: Boolean = false
    )

    fun build(videoId: String, videoUrl: String, preferVideo: Boolean = false): String {
        val encodedId = URLEncoder.encode(videoId, StandardCharsets.UTF_8.name())
        val encodedUrl = URLEncoder.encode(videoUrl, StandardCharsets.UTF_8.name())
        val modeSuffix = if (preferVideo) "&mode=video" else ""
        return "$SCHEME://video?id=$encodedId&url=$encodedUrl$modeSuffix"
    }

    fun parse(rawUri: String): Target? {
        val uri = runCatching { URI(rawUri) }.getOrNull() ?: return null
        if (!SCHEME.equals(uri.scheme, ignoreCase = true)) return null
        val query = uri.rawQuery ?: return null

        var videoId: String? = null
        var videoUrl: String? = null
        var preferVideo = false
        for (pair in query.split("&")) {
            val eqIndex = pair.indexOf('=')
            if (eqIndex <= 0) continue
            val key = URLDecoder.decode(pair.substring(0, eqIndex), StandardCharsets.UTF_8.name())
            val value = URLDecoder.decode(pair.substring(eqIndex + 1), StandardCharsets.UTF_8.name())
            when (key) {
                "id" -> videoId = value
                "url" -> videoUrl = value
                "mode" -> preferVideo = value.equals("video", ignoreCase = true)
            }
        }
        val id = videoId?.takeIf { it.isNotBlank() } ?: return null
        val url = videoUrl?.takeIf { it.isNotBlank() } ?: return null
        return Target(videoId = id, videoUrl = url, preferVideo = preferVideo)
    }
}
