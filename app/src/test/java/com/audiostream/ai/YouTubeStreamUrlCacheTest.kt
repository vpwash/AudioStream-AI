package com.audiostream.ai.data.remote

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubeStreamUrlCacheTest {

    @Test
    fun `cache returns stored URL within TTL without re-resolving`() = runTest {
        var now = 1_000L
        var resolveCount = 0
        val cache = YouTubeStreamUrlCache(ttlMs = 10_000L, clockMs = { now })

        val first = cache.getOrResolve("vid1") {
            resolveCount++
            "https://example.com/audio1.m4a"
        }
        now = 5_000L
        val second = cache.getOrResolve("vid1") {
            resolveCount++
            "https://example.com/audio2.m4a"
        }

        assertEquals("https://example.com/audio1.m4a", first)
        assertEquals("https://example.com/audio1.m4a", second)
        assertEquals(1, resolveCount)
    }

    @Test
    fun `expired cache entry triggers fresh resolution`() = runTest {
        var now = 1_000L
        var resolveCount = 0
        val cache = YouTubeStreamUrlCache(ttlMs = 10_000L, clockMs = { now })

        val first = cache.getOrResolve("vid1") {
            resolveCount++
            "https://example.com/old.m4a"
        }
        now = 11_001L
        val second = cache.getOrResolve("vid1") {
            resolveCount++
            "https://example.com/new.m4a"
        }

        assertEquals("https://example.com/old.m4a", first)
        assertEquals("https://example.com/new.m4a", second)
        assertEquals(2, resolveCount)
    }

    @Test
    fun `invalidate removes cached entry and forces re-resolution`() = runTest {
        var resolveCount = 0
        val cache = YouTubeStreamUrlCache(ttlMs = 60_000L, clockMs = { 1_000L })

        cache.getOrResolve("vid1") {
            resolveCount++
            "https://example.com/v1.m4a"
        }
        cache.invalidate("vid1")
        val afterInvalidate = cache.getOrResolve("vid1") {
            resolveCount++
            "https://example.com/v2.m4a"
        }

        assertEquals("https://example.com/v2.m4a", afterInvalidate)
        assertEquals(2, resolveCount)
    }

    @Test
    fun `YouTubeLazyUri round-trips id and url with query parameters`() {
        val originalId = "abc123XYZ00"
        val originalUrl = "https://www.youtube.com/watch?v=abc123XYZ00&t=42"

        val built = YouTubeLazyUri.build(originalId, originalUrl)
        val parsed = YouTubeLazyUri.parse(built)

        assertEquals(YouTubeLazyUri.Target(originalId, originalUrl), parsed)
    }

    @Test
    fun `YouTubeLazyUri round-trips video mode flag`() {
        val originalId = "vid98765432"
        val originalUrl = "https://www.youtube.com/watch?v=vid98765432"

        val builtVideo = YouTubeLazyUri.build(originalId, originalUrl, preferVideo = true)
        val parsedVideo = YouTubeLazyUri.parse(builtVideo)

        assertEquals(YouTubeLazyUri.Target(originalId, originalUrl, preferVideo = true), parsedVideo)
    }

    @Test
    fun `YouTubeLazyUri returns null for direct HTTP or file URLs`() {
        assertNull(YouTubeLazyUri.parse("https://example.com/episode.mp3"))
        assertNull(YouTubeLazyUri.parse("file:///storage/emulated/0/ep.mp3"))
        assertNull(YouTubeLazyUri.parse("audiostream-yt://video?id=onlyId"))
    }
}
