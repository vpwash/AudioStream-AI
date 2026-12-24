package com.audiostream.ai.data.remote

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceSearchTest {

    private val api = PodcastSearchApi(OkHttpClient())

    @Test
    fun `parseResponse maps valid podcasts and skips items without feedUrl`() {
        val json = """
            {
              "resultCount": 3,
              "results": [
                {
                  "collectionId": 101,
                  "collectionName": "Syntax FM",
                  "artistName": "Wes Bos & Scott Tolinski",
                  "feedUrl": "https://feed.syntax.fm/rss",
                  "artworkUrl600": "https://img.example.com/600.jpg",
                  "artworkUrl100": "https://img.example.com/100.jpg",
                  "primaryGenreName": "Technology"
                },
                {
                  "collectionId": 102,
                  "collectionName": "Fallback Art Cast",
                  "artistName": "Host",
                  "feedUrl": "https://example.com/feed.xml",
                  "artworkUrl100": "https://img.example.com/small.jpg"
                },
                {
                  "collectionId": 103,
                  "collectionName": "No Feed Podcast",
                  "artistName": "Ghost"
                }
              ]
            }
        """.trimIndent()

        val results = api.parseResponse(json)
        assertEquals(2, results.size)
        assertEquals("Syntax FM", results[0].title)
        assertEquals("https://feed.syntax.fm/rss", results[0].url)
        assertEquals("https://img.example.com/600.jpg", results[0].artworkUrl)
        assertEquals("Wes Bos & Scott Tolinski • Technology", results[0].subtitle)
        assertEquals(SearchResultKind.PODCAST, results[0].kind)

        assertEquals("https://img.example.com/small.jpg", results[1].artworkUrl)
        assertEquals("Host", results[1].subtitle)
    }

    @Test
    fun `parseResponse handles blank or malformed JSON gracefully`() {
        assertTrue(api.parseResponse("").isEmpty())
        assertTrue(api.parseResponse("{not valid json").isEmpty())
    }

    @Test
    fun `formatSubscriberCount formats ranges cleanly`() {
        assertEquals("YouTube Channel", YouTubeRepository.formatSubscriberCount(-1L))
        assertEquals("420 subscribers", YouTubeRepository.formatSubscriberCount(420L))
        assertEquals("12.5K subscribers", YouTubeRepository.formatSubscriberCount(12_500L))
        assertEquals("2.4M subscribers", YouTubeRepository.formatSubscriberCount(2_400_000L))
    }

    @Test
    fun `SourceSearchMerger interleaves unequal lists`() {
        val p1 = SourceSearchResult("p1", "P1", "sub", "u1", null, SearchResultKind.PODCAST)
        val p2 = SourceSearchResult("p2", "P2", "sub", "u2", null, SearchResultKind.PODCAST)
        val c1 = SourceSearchResult("c1", "C1", "sub", "u3", null, SearchResultKind.YOUTUBE_CHANNEL)

        val merged = SourceSearchMerger.interleave(listOf(p1, p2), listOf(c1))
        assertEquals(listOf("p1", "c1", "p2"), merged.map { it.id })
    }
}
