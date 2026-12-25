package com.audiostream.ai

import com.audiostream.ai.data.remote.AppVersionComparator
import com.audiostream.ai.data.remote.GitHubUpdateChecker
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubUpdateCheckerTest {

    @Test
    fun versionComparatorHandlesSemverAndPrefixes() {
        assertTrue(AppVersionComparator.isNewer("v1.0.1", "1.0.0"))
        assertTrue(AppVersionComparator.isNewer("v1.10.0", "1.2.9"))
        assertTrue(AppVersionComparator.isNewer("2.0", "1.9.9"))
        assertTrue(AppVersionComparator.isNewer("1.2.0", "1.2.0-beta.1"))

        assertFalse(AppVersionComparator.isNewer("v1.0.0", "1.0.0"))
        assertFalse(AppVersionComparator.isNewer("1.0.0", "1.0.1"))
        assertFalse(AppVersionComparator.isNewer("1.2.0-beta.1", "1.2.0"))
    }

    @Test
    fun parseReleaseSelectsSignedArm64ApkAsset() {
        val checker = GitHubUpdateChecker(OkHttpClient())
        val sampleJson = """
            {
              "tag_name": "v1.2.0",
              "name": "AudioStream AI v1.2.0",
              "body": "- Fixed offline Whisper transcription\n- Added in-app GitHub updates",
              "html_url": "https://github.com/vpwash/AudioStream-AI/releases/tag/v1.2.0",
              "published_at": "2026-12-25T06:00:00Z",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "checksums.txt",
                  "browser_download_url": "https://github.com/vpwash/AudioStream-AI/releases/download/v1.2.0/checksums.txt",
                  "size": 120
                },
                {
                  "name": "app-release-unsigned.apk",
                  "browser_download_url": "https://github.com/vpwash/AudioStream-AI/releases/download/v1.2.0/app-release-unsigned.apk",
                  "size": 50000000
                },
                {
                  "name": "AudioStreamAI-v1.2.0-arm64.apk",
                  "browser_download_url": "https://github.com/vpwash/AudioStream-AI/releases/download/v1.2.0/AudioStreamAI-v1.2.0-arm64.apk",
                  "size": 58720256
                }
              ]
            }
        """.trimIndent()

        val release = checker.parseRelease(sampleJson)
        assertNotNull(release)
        assertEquals("v1.2.0", release!!.tagName)
        assertEquals("1.2.0", release.versionName)
        assertEquals("AudioStreamAI-v1.2.0-arm64.apk", release.apkName)
        assertEquals(58720256L, release.apkSizeBytes)
        assertTrue(release.releaseNotes.contains("Fixed offline Whisper transcription"))
    }

    @Test
    fun parseReleaseReturnsNullWhenNoApkAssetExists() {
        val checker = GitHubUpdateChecker(OkHttpClient())
        val sampleJson = """
            {
              "tag_name": "v1.1.0",
              "name": "Source only",
              "draft": false,
              "assets": [
                {
                  "name": "notes.txt",
                  "browser_download_url": "https://example.com/notes.txt",
                  "size": 42
                }
              ]
            }
        """.trimIndent()

        assertNull(checker.parseRelease(sampleJson))
    }
}
