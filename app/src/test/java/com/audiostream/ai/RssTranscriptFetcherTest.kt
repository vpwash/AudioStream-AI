package com.audiostream.ai.data.remote

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RssTranscriptFetcherTest {

    private val fetcher = RssTranscriptFetcher(OkHttpClient())

    @Test
    fun `parses WebVTT transcript into timestamped chunks`() {
        val vtt = """
            WEBVTT

            00:00:00.000 --> 00:00:05.000
            <v Host>Welcome to the podcast.

            00:00:05.500 --> 00:00:11.000
            Today we talk about Android audio.

            00:00:30.000 --> 00:00:45.000
            This episode is <b>sponsored by</b> Acme VPN. Use promo code TEST.
        """.trimIndent()

        val chunks = fetcher.parseToChunks("ep-vtt", vtt, mimeType = "text/vtt")
        assertEquals(1, chunks.size)
        val text = chunks[0].textWithTimestamps
        assertTrue(text.contains("[0s-11s] Welcome to the podcast. Today we talk about Android audio."))
        assertTrue(text.contains("[30s-45s] This episode is sponsored by Acme VPN. Use promo code TEST."))
    }

    @Test
    fun `parses SRT transcript into timestamped lines`() {
        val srt = """
            1
            00:00:01,000 --> 00:00:04,500
            Hello listeners!

            2
            00:01:00,000 --> 00:01:15,000
            Go to acme.com/show for 20 percent off.
        """.trimIndent()

        val lines = fetcher.parseTranscriptLines(srt, mimeType = "application/srt")
        assertEquals(2, lines.size)
        assertEquals(1_000L, lines[0].startMs)
        assertEquals(4_500L, lines[0].endMs)
        assertEquals("Hello listeners!", lines[0].text)
        assertEquals(60_000L, lines[1].startMs)
        assertEquals(75_000L, lines[1].endMs)
    }

    @Test
    fun `parses Podcasting 2_0 JSON transcript`() {
        val jsonTranscript = """
            {
              "version": "1.0.0",
              "segments": [
                { "startTime": 0.0, "endTime": 6.5, "body": "Welcome back everyone." },
                { "startTime": 25.0, "endTime": 42.0, "body": "Brought to you by Acme Coffee." }
              ]
            }
        """.trimIndent()

        val chunks = fetcher.parseToChunks("ep-json", jsonTranscript, mimeType = "application/json")
        assertEquals(1, chunks.size)
        assertTrue(chunks[0].textWithTimestamps.contains("[0s-6s] Welcome back everyone."))
        assertTrue(chunks[0].textWithTimestamps.contains("[25s-42s] Brought to you by Acme Coffee."))
    }
}
