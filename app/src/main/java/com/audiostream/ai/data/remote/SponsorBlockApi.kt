package com.audiostream.ai.data.remote

import com.audiostream.ai.data.local.entity.SkipSegmentEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
private data class SponsorBlockResponseItem(
    val segment: List<Double> = emptyList(),
    val category: String = "sponsor",
    @SerialName("UUID") val uuid: String = ""
)

class SponsorBlockApi(
    private val okHttpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    suspend fun fetchSkipSegments(
        videoId: String,
        categories: Set<String> = DEFAULT_CATEGORIES
    ): List<SkipSegmentEntity> = withContext(Dispatchers.IO) {
        if (videoId.isBlank() || categories.isEmpty()) return@withContext emptyList()

        val categoriesJson = json.encodeToString(categories.toList())
        val url = "https://sponsor.ajay.app/api/skipSegments".toHttpUrl().newBuilder()
            .addQueryParameter("videoID", videoId)
            .addQueryParameter("categories", categoriesJson)
            .build()

        val request = Request.Builder()
            .url(url)
            .get()
            .build()

        okHttpClient.newCall(request).execute().use { response ->
            if (response.code == 404) {
                return@withContext emptyList()
            }
            if (!response.isSuccessful) {
                return@withContext emptyList()
            }
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return@withContext emptyList()

            val items = json.decodeFromString<List<SponsorBlockResponseItem>>(body)
            items.mapNotNull { item ->
                if (item.segment.size < 2) return@mapNotNull null
                val startMs = (item.segment[0] * 1000.0).toLong().coerceAtLeast(0L)
                val endMs = (item.segment[1] * 1000.0).toLong()
                if (endMs <= startMs) return@mapNotNull null
                SkipSegmentEntity(
                    mediaItemId = videoId,
                    startMs = startMs,
                    endMs = endMs,
                    source = SkipSegmentEntity.SOURCE_SPONSORBLOCK,
                    label = item.category,
                    isEnabled = true
                )
            }
        }
    }

    companion object {
        val DEFAULT_CATEGORIES = setOf("sponsor", "selfpromo", "interaction", "intro", "outro")
    }
}
