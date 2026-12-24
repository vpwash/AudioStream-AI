package com.audiostream.ai.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

enum class SearchScope(val label: String) {
    ALL("All"),
    PODCASTS("Podcasts"),
    YOUTUBE_CHANNELS("YT Channels"),
    YOUTUBE_VIDEOS("YT Videos")
}

enum class SearchResultKind {
    PODCAST,
    YOUTUBE_CHANNEL,
    YOUTUBE_VIDEO
}

data class SourceSearchResult(
    val id: String,
    val title: String,
    val subtitle: String,
    val url: String,
    val artworkUrl: String?,
    val kind: SearchResultKind
)

object SourceSearchMerger {
    fun interleave(
        first: List<SourceSearchResult>,
        second: List<SourceSearchResult>
    ): List<SourceSearchResult> {
        val maxSize = maxOf(first.size, second.size)
        val merged = ArrayList<SourceSearchResult>(first.size + second.size)
        for (i in 0 until maxSize) {
            if (i < first.size) merged.add(first[i])
            if (i < second.size) merged.add(second[i])
        }
        return merged
    }
}

@Serializable
private data class ItunesSearchResponse(
    val results: List<ItunesPodcastItem> = emptyList()
)

@Serializable
private data class ItunesPodcastItem(
    val collectionId: Long? = null,
    val collectionName: String = "",
    val artistName: String = "",
    val feedUrl: String? = null,
    val artworkUrl600: String? = null,
    val artworkUrl100: String? = null,
    val primaryGenreName: String? = null
)

class PodcastSearchApi(
    private val okHttpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    suspend fun searchPodcasts(query: String, limit: Int = 20): List<SourceSearchResult> =
        withContext(Dispatchers.IO) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return@withContext emptyList()

            val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
                .addQueryParameter("media", "podcast")
                .addQueryParameter("entity", "podcast")
                .addQueryParameter("limit", limit.coerceIn(1, 50).toString())
                .addQueryParameter("term", trimmed)
                .build()

            val request = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", "AudioStreamAI/1.0 (Android)")
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Podcast search failed with HTTP ${response.code}")
                }
                val body = response.body?.string().orEmpty()
                parseResponse(body)
            }
        }

    fun parseResponse(body: String): List<SourceSearchResult> {
        if (body.isBlank()) return emptyList()
        val parsed = runCatching {
            json.decodeFromString<ItunesSearchResponse>(body)
        }.getOrNull() ?: return emptyList()

        return parsed.results.mapNotNull { item ->
            val feedUrl = item.feedUrl?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = item.collectionName.ifBlank { return@mapNotNull null }
            val subtitle = buildString {
                if (item.artistName.isNotBlank()) append(item.artistName)
                if (!item.primaryGenreName.isNullOrBlank()) {
                    if (isNotEmpty()) append(" • ")
                    append(item.primaryGenreName)
                }
                if (isEmpty()) append("Podcast RSS")
            }
            SourceSearchResult(
                id = "pod_${item.collectionId ?: feedUrl.hashCode()}",
                title = title,
                subtitle = subtitle,
                url = feedUrl,
                artworkUrl = item.artworkUrl600?.takeIf { it.isNotBlank() }
                    ?: item.artworkUrl100?.takeIf { it.isNotBlank() },
                kind = SearchResultKind.PODCAST
            )
        }
    }
}
