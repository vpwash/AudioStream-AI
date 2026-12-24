package com.audiostream.ai.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShareIntentParserTest {

    @Test
    fun `extracts YouTube URL from shared text with surrounding prose`() {
        val text = "Watch this great talk! https://youtu.be/abc123XYZ00?t=42."
        assertEquals("https://youtu.be/abc123XYZ00?t=42", ShareIntentParser.extractFirstUrl(text))
    }

    @Test
    fun `extracts plain RSS feed URL`() {
        assertEquals(
            "https://feed.syntax.fm/rss",
            ShareIntentParser.extractFirstUrl("  https://feed.syntax.fm/rss  ")
        )
    }

    @Test
    fun `returns null when shared text has no HTTP URL`() {
        assertNull(ShareIntentParser.extractFirstUrl("Just some text without a link"))
        assertNull(ShareIntentParser.extractFirstUrl(null))
        assertNull(ShareIntentParser.extractFirstUrl(""))
    }
}
