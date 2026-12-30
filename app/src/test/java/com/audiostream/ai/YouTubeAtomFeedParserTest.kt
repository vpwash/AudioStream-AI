package com.audiostream.ai.data.remote

import com.audiostream.ai.data.local.entity.FeedSourceEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.io.ByteArrayInputStream

class YouTubeAtomFeedParserTest {

    @Test
    fun `parses YouTube channel Atom feed with exact ISO timestamps`() {
        val atom = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns:yt="http://www.youtube.com/xml/schemas/2015" xmlns:media="http://search.yahoo.com/mrss/" xmlns="http://www.w3.org/2005/Atom">
              <title>Test Tech Channel</title>
              <author><name>Test Tech Channel</name></author>
              <entry>
                <yt:videoId>vidOlder1234</yt:videoId>
                <title>Older Video</title>
                <link rel="alternate" href="https://www.youtube.com/watch?v=vidOlder1234"/>
                <author><name>Test Tech Channel</name></author>
                <published>2026-12-29T12:00:00+00:00</published>
                <media:group>
                  <media:thumbnail url="https://i.ytimg.com/vi/vidOlder1234/hqdefault.jpg"/>
                </media:group>
              </entry>
              <entry>
                <yt:videoId>vidNewer5678</yt:videoId>
                <title>Newest Upload</title>
                <link rel="alternate" href="https://www.youtube.com/watch?v=vidNewer5678"/>
                <author><name>Test Tech Channel</name></author>
                <published>2026-12-30T17:00:20+00:00</published>
                <media:group>
                  <media:thumbnail url="https://i.ytimg.com/vi/vidNewer5678/hqdefault.jpg"/>
                </media:group>
              </entry>
            </feed>
        """.trimIndent()

        val parsed = YouTubeAtomFeedParser.parse(
            inputStream = ByteArrayInputStream(atom.toByteArray()),
            sourceId = "yt_ch_UCXuqSBlHAE6Xw-yeJA0Tunw",
            sourceType = FeedSourceEntity.TYPE_YOUTUBE_CHANNEL,
            sourceUrl = "https://www.youtube.com/channel/UCXuqSBlHAE6Xw-yeJA0Tunw",
            parserProvider = { KXmlParser() }
        )

        assertEquals("Test Tech Channel", parsed.source.title)
        assertEquals(2, parsed.items.size)
        assertEquals("vidNewer5678", parsed.items[0].id)
        assertEquals("Newest Upload", parsed.items[0].title)
        assertEquals("https://i.ytimg.com/vi/vidNewer5678/hqdefault.jpg", parsed.items[0].artworkUrl)
        assertTrue(parsed.items[0].publishedAt > parsed.items[1].publishedAt)
    }

    @Test
    fun `builds YouTube Atom feed URLs for channels and playlists`() {
        val repo = YouTubeRepository()
        assertEquals(
            "https://www.youtube.com/feeds/videos.xml?channel_id=UCXuqSBlHAE6Xw-yeJA0Tunw",
            repo.buildAtomFeedUrl("yt_ch_UCXuqSBlHAE6Xw-yeJA0Tunw", "https://www.youtube.com/@LinusTechTips")
        )
        assertEquals(
            "https://www.youtube.com/feeds/videos.xml?playlist_id=PL1234567890",
            repo.buildAtomFeedUrl("yt_pl_PL1234567890", "https://www.youtube.com/playlist?list=PL1234567890")
        )
        assertNull(
            repo.buildAtomFeedUrl("yt_saved_singles", "https://www.youtube.com")
        )
    }
}
