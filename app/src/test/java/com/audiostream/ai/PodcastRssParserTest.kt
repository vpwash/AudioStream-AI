package com.audiostream.ai.data.remote

import org.junit.Assert.assertEquals
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.io.ByteArrayInputStream

class PodcastRssParserTest {

    private val parser = PodcastRssParser()

    @Test
    fun `parses podcast RSS durations correctly`() {
        assertEquals(90_000L, PodcastRssParser.parseDurationMs("90"))
        assertEquals(150_000L, PodcastRssParser.parseDurationMs("02:30"))
        assertEquals(3_723_000L, PodcastRssParser.parseDurationMs("01:02:03"))
        assertEquals(0L, PodcastRssParser.parseDurationMs("invalid"))
    }

    @Test
    fun `parses OPML entries`() {
        val opml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <opml version="2.0">
              <body>
                <outline text="Tech" title="Tech">
                  <outline text="Syntax FM" type="rss" xmlUrl="https://feed.syntax.fm/rss" />
                  <outline title="Hard Fork" type="rss" xmlUrl="https://feeds.simplecast.com/l2i9YnTd" />
                </outline>
              </body>
            </opml>
        """.trimIndent()

        val entries = parser.parseOpml(
            ByteArrayInputStream(opml.toByteArray()),
            parserProvider = { KXmlParser() }
        )

        assertEquals(2, entries.size)
        assertEquals("Syntax FM", entries[0].title)
        assertEquals("https://feed.syntax.fm/rss", entries[0].xmlUrl)
        assertEquals("Hard Fork", entries[1].title)
    }

    @Test
    fun `parses podcast RSS XML feed`() {
        val rss = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
              <channel>
                <title>Test Cast</title>
                <itunes:author>Host Name</itunes:author>
                <itunes:image href="https://example.com/art.png" />
                <item>
                  <title>Episode 1</title>
                  <guid>ep-guid-1</guid>
                  <itunes:duration>12:34</itunes:duration>
                  <pubDate>Mon, 01 Dec 2025 10:00:00 +0000</pubDate>
                  <enclosure url="https://example.com/ep1.mp3" type="audio/mpeg" length="12345" />
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val parsed = parser.parseRss(
            inputStream = ByteArrayInputStream(rss.toByteArray()),
            feedUrl = "https://example.com/feed.xml",
            parserProvider = { KXmlParser() }
        )

        assertEquals("Test Cast", parsed.source.title)
        assertEquals("https://example.com/art.png", parsed.source.artworkUrl)
        assertEquals(1, parsed.episodes.size)
        assertEquals("Episode 1", parsed.episodes[0].title)
        assertEquals(754_000L, parsed.episodes[0].durationMs)
        assertEquals("https://example.com/ep1.mp3", parsed.episodes[0].remoteUrl)
    }

    @Test
    fun `parses podcast transcript tag preferring timestamped VTT over SRT and plain text`() {
        val rss = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:podcast="https://podcastindex.org/namespace/1.0">
              <channel>
                <title>Podcasting 2.0 Show</title>
                <item>
                  <title>Ep With Transcripts</title>
                  <guid>ep-t-1</guid>
                  <enclosure url="https://example.com/ep.mp3" type="audio/mpeg" length="100" />
                  <podcast:transcript url="https://example.com/ep.txt" type="text/plain" />
                  <podcast:transcript url="https://example.com/ep.srt" type="application/srt" />
                  <podcast:transcript url="https://example.com/ep.vtt" type="text/vtt" rel="captions" />
                </item>
                <item>
                  <title>Ep Plain Text Only</title>
                  <guid>ep-t-2</guid>
                  <enclosure url="https://example.com/ep2.mp3" type="audio/mpeg" length="100" />
                  <podcast:transcript url="https://example.com/ep2.txt" type="text/plain" />
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val parsed = parser.parseRss(
            inputStream = ByteArrayInputStream(rss.toByteArray()),
            feedUrl = "https://example.com/p2.xml",
            parserProvider = { KXmlParser() }
        )

        assertEquals(2, parsed.episodes.size)
        assertEquals("https://example.com/ep.vtt", parsed.episodes[0].transcriptUrl)
        assertEquals("text/vtt", parsed.episodes[0].transcriptMimeType)
        assertEquals(null, parsed.episodes[1].transcriptUrl)
    }

    @Test
    fun `parses and cleans HTML episode show notes from RSS`() {
        val rss = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/">
              <channel>
                <title>Show Notes Cast</title>
                <item>
                  <title>Deep Dive</title>
                  <guid>ep-notes-1</guid>
                  <description>Short summary.</description>
                  <content:encoded><![CDATA[<p>Welcome to our <b>deep dive</b> &amp; Q&amp;A!</p><ul><li>Topic one</li><li>Topic two</li></ul>]]></content:encoded>
                  <enclosure url="https://example.com/ep.mp3" type="audio/mpeg" length="100" />
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val parsed = parser.parseRss(
            inputStream = ByteArrayInputStream(rss.toByteArray()),
            feedUrl = "https://example.com/notes.xml",
            parserProvider = { KXmlParser() }
        )

        val desc = parsed.episodes[0].description
        assertEquals("Welcome to our deep dive & Q&A!\n\n• Topic one\n\n• Topic two", desc)
    }
}
