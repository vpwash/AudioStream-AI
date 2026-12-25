package com.audiostream.ai.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

data class GitHubReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseName: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val publishedAt: String,
    val apkName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long
)

@Serializable
private data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val name: String? = null,
    val body: String? = null,
    @SerialName("html_url") val htmlUrl: String = "",
    @SerialName("published_at") val publishedAt: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAssetDto> = emptyList()
)

@Serializable
private data class GitHubAssetDto(
    val name: String = "",
    @SerialName("browser_download_url") val browserDownloadUrl: String = "",
    val size: Long = 0L,
    @SerialName("content_type") val contentType: String? = null
)

class GitHubUpdateChecker(
    private val okHttpClient: OkHttpClient,
    private val owner: String = DEFAULT_OWNER,
    private val repo: String = DEFAULT_REPO
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchLatestRelease(): GitHubReleaseInfo? = withContext(Dispatchers.IO) {
        // Prefer the official latest stable release; fall back to the newest non-draft release
        // (e.g., if only pre-releases have been published).
        val latestUrl = "https://api.github.com/repos/$owner/$repo/releases/latest"
        val latestBody = fetchJsonIfOk(latestUrl)
        if (latestBody != null) {
            parseRelease(latestBody)?.let { return@withContext it }
        }

        val listUrl = "https://api.github.com/repos/$owner/$repo/releases?per_page=5"
        val listBody = fetchJsonOrThrow(listUrl)
        parseLatestFromList(listBody)
    }

    internal fun parseRelease(rawJson: String): GitHubReleaseInfo? {
        val dto = json.decodeFromString(GitHubReleaseDto.serializer(), rawJson)
        return dto.toReleaseInfo()
    }

    internal fun parseLatestFromList(rawJson: String): GitHubReleaseInfo? {
        val list = json.decodeFromString(
            kotlinx.serialization.builtins.ListSerializer(GitHubReleaseDto.serializer()),
            rawJson
        )
        return list.firstOrNull { !it.draft }?.toReleaseInfo()
    }

    private fun GitHubReleaseDto.toReleaseInfo(): GitHubReleaseInfo? {
        if (draft) return null
        val apkAsset = selectBestApkAsset(assets) ?: return null
        val cleanTag = tagName.trim()
        return GitHubReleaseInfo(
            tagName = cleanTag,
            versionName = AppVersionComparator.normalize(cleanTag),
            releaseName = name?.takeIf { it.isNotBlank() } ?: cleanTag,
            releaseNotes = body?.trim().orEmpty(),
            htmlUrl = htmlUrl,
            publishedAt = publishedAt.orEmpty(),
            apkName = apkAsset.name,
            apkDownloadUrl = apkAsset.browserDownloadUrl,
            apkSizeBytes = apkAsset.size
        )
    }

    private fun selectBestApkAsset(assets: List<GitHubAssetDto>): GitHubAssetDto? {
        val apkAssets = assets.filter {
            it.name.endsWith(".apk", ignoreCase = true) && it.browserDownloadUrl.isNotBlank()
        }
        if (apkAssets.isEmpty()) return null
        // Prefer arm64-v8a or universal release APKs when multiple artifacts exist
        return apkAssets.firstOrNull { it.name.contains("arm64", ignoreCase = true) && !it.name.contains("unsigned", ignoreCase = true) }
            ?: apkAssets.firstOrNull { !it.name.contains("unsigned", ignoreCase = true) }
            ?: apkAssets.first()
    }

    private fun fetchJsonIfOk(url: String): String? {
        val request = buildRequest(url)
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            return response.body?.string()
        }
    }

    private fun fetchJsonOrThrow(url: String): String {
        val request = buildRequest(url)
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("GitHub API returned HTTP ${response.code}")
            }
            return response.body?.string()
                ?: throw IllegalStateException("Empty response from GitHub API")
        }
    }

    private fun buildRequest(url: String): Request {
        return Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "AudioStreamAI-Android")
            .build()
    }

    companion object {
        const val DEFAULT_OWNER = "vpwash"
        const val DEFAULT_REPO = "AudioStream-AI"
    }
}

object AppVersionComparator {

    fun normalize(version: String): String {
        return version.trim().removePrefix("v").removePrefix("V")
    }

    /**
     * Returns true when [remoteVersion] is strictly newer than [currentVersion].
     */
    fun isNewer(remoteVersion: String, currentVersion: String): Boolean {
        return compare(remoteVersion, currentVersion) > 0
    }

    /**
     * Compares two version strings (e.g. "v1.2.3" vs "1.2.0", or "1.2.0" vs "1.2.0-beta.1").
     * Returns > 0 if [a] > [b], < 0 if [a] < [b], or 0 if equal.
     */
    fun compare(a: String, b: String): Int {
        val parsedA = parse(a)
        val parsedB = parse(b)

        val maxLen = maxOf(parsedA.numbers.size, parsedB.numbers.size)
        for (i in 0 until maxLen) {
            val numA = parsedA.numbers.getOrElse(i) { 0 }
            val numB = parsedB.numbers.getOrElse(i) { 0 }
            if (numA != numB) return numA.compareTo(numB)
        }

        // Stable release (no pre-release suffix) is newer than a pre-release with the same numbers
        val preA = parsedA.preRelease
        val preB = parsedB.preRelease
        return when {
            preA == null && preB == null -> 0
            preA == null -> 1
            preB == null -> -1
            else -> preA.compareTo(preB, ignoreCase = true)
        }
    }

    private data class ParsedVersion(
        val numbers: List<Int>,
        val preRelease: String?
    )

    private fun parse(raw: String): ParsedVersion {
        val cleaned = normalize(raw)
        val dashIdx = cleaned.indexOf('-')
        val core = if (dashIdx >= 0) cleaned.substring(0, dashIdx) else cleaned
        val preRelease = if (dashIdx >= 0) cleaned.substring(dashIdx + 1).ifBlank { null } else null

        val numbers = core.split('.')
            .mapNotNull { part -> part.takeWhile { it.isDigit() }.toIntOrNull() }
            .ifEmpty { listOf(0) }

        return ParsedVersion(numbers = numbers, preRelease = preRelease)
    }
}
