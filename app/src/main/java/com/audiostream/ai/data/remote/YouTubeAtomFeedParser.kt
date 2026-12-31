package com.audiostream.ai.data.remote

import android.util.Xml
import com.audiostream.ai.data.local.entity.FeedSourceEntity
import com.audiostream.ai.data.local.entity.MediaItemEntity
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.InputStream
import java.time.OffsetDateTime
import java.util.Locale

/**
 * Parses YouTube's official Atom XML feeds:
 * - Channel:  https://www.youtube.com/feeds/videos.xml?channel_id=UC...
 * - Playlist: https://www.youtube.com/feeds/videos.xml?playlist_id=PL...
 *
 * Much faster and more reliable than HTML/Innertube scraping for checking new uploads,
 * and provides exact ISO-8601 publish timestamps.
 */
object YouTubeAtomFeedParser {

    fun parse(
        inputStream: InputStream,
        sourceId: String,
        sourceType: String,
        sourceUrl: String,
        fallbackArtworkUrl: String? = null,
        parserProvider: () -> XmlPullParser = { createDefaultParser() }
    ): ParsedYouTubeSource {
        val parser = parserProvider()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(inputStream, null)

        var feedTitle: String? = null
        var feedAuthor: String? = null
        val items = mutableListOf<MediaItemEntity>()

        var inEntry = false
        var inAuthor = false
        var currentTag: String? = null

        var entryVideoId: String? = null
        var entryTitle: String? = null
        var entryAuthor: String? = null
        var entryPublishedMs = 0L
        var entryThumbnailUrl: String? = null
        var entryVideoUrl: String? = null
        var entryDescription: String? = null

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val name = parser.name?.lowercase(Locale.US) ?: ""
                    currentTag = name
                    when (name) {
                        "entry" -> {
                            inEntry = true
                            entryVideoId = null
                            entryTitle = null
                            entryAuthor = null
                            entryPublishedMs = 0L
                            entryThumbnailUrl = null
                            entryVideoUrl = null
                            entryDescription = null
                        }
                        "author" -> inAuthor = true
                        "link" -> {
                            if (inEntry) {
                                val rel = parser.getAttributeValue(null, "rel")
                                val href = parser.getAttributeValue(null, "href")
                                if ((rel == null || rel == "alternate") && !href.isNullOrBlank()) {
                                    entryVideoUrl = href
                                }
                            }
                        }
                        "thumbnail" -> {
                            if (inEntry) {
                                val url = parser.getAttributeValue(null, "url")
                                if (!url.isNullOrBlank()) {
                                    entryThumbnailUrl = url
                                }
                            }
                        }
                    }
                }

                XmlPullParser.TEXT -> {
                    val text = parser.text?.trim().orEmpty()
                    if (text.isNotEmpty() && currentTag != null) {
                        if (inEntry) {
                            when (currentTag) {
                                "videoid" -> if (entryVideoId.isNullOrBlank()) entryVideoId = text
                                "title" -> if (entryTitle.isNullOrBlank()) entryTitle = text
                                "name" -> if (inAuthor && entryAuthor.isNullOrBlank()) entryAuthor = text
                                "published" -> if (entryPublishedMs == 0L) {
                                    entryPublishedMs = parseIsoTimestampMs(text)
                                }
                                "description" -> if (entryDescription.isNullOrBlank()) entryDescription = text
                            }
                        } else {
                            when (currentTag) {
                                "title" -> if (feedTitle.isNullOrBlank()) feedTitle = text
                                "name" -> if (inAuthor && feedAuthor.isNullOrBlank()) feedAuthor = text
                            }
                        }
                    }
                }

                XmlPullParser.END_TAG -> {
                    val name = parser.name?.lowercase(Locale.US) ?: ""
                    when (name) {
                        "author" -> inAuthor = false
                        "entry" -> {
                            val vid = entryVideoId?.takeIf { it.isNotBlank() }
                                ?: entryVideoUrl?.let { YouTubeRepository.extractVideoId(it) }
                            if (!vid.isNullOrBlank()) {
                                val url = entryVideoUrl?.takeIf { it.isNotBlank() }
                                    ?: "https://www.youtube.com/watch?v=$vid"
                                val thumb = entryThumbnailUrl
                                    ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                                items.add(
                                    MediaItemEntity(
                                        id = vid,
                                        sourceId = sourceId,
                                        type = MediaItemEntity.TYPE_YOUTUBE,
                                        title = entryTitle?.takeIf { it.isNotBlank() } ?: "YouTube Video",
                                        author = entryAuthor?.takeIf { it.isNotBlank() }
                                            ?: feedAuthor?.takeIf { it.isNotBlank() }
                                            ?: feedTitle?.takeIf { it.isNotBlank() }
                                            ?: "YouTube",
                                        artworkUrl = thumb,
                                        durationMs = 0L,
                                        publishedAt = if (entryPublishedMs > 0L) entryPublishedMs else System.currentTimeMillis(),
                                        remoteUrl = url,
                                        description = entryDescription?.takeIf { it.isNotBlank() }
                                    )
                                )
                            }
                            inEntry = false
                        }
                    }
                    currentTag = null
                }
            }
            eventType = parser.next()
        }

        val source = FeedSourceEntity(
            id = sourceId,
            type = sourceType,
            title = feedTitle?.takeIf { it.isNotBlank() } ?: "YouTube Channel",
            url = sourceUrl,
            artworkUrl = fallbackArtworkUrl ?: items.firstOrNull()?.artworkUrl,
            lastSyncedAt = System.currentTimeMillis()
        )
        return ParsedYouTubeSource(
            source = source,
            items = items.sortedByDescending { it.publishedAt }
        )
    }

    internal fun parseIsoTimestampMs(raw: String): Long {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return 0L
        return runCatching {
            OffsetDateTime.parse(trimmed).toInstant().toEpochMilli()
        }.getOrDefault(0L)
    }

    private fun createDefaultParser(): XmlPullParser {
        return try {
            Xml.newPullParser()
        } catch (_: Throwable) {
            XmlPullParserFactory.newInstance().newPullParser()
        }
    }
}
