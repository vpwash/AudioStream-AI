package com.audiostream.ai.data.remote

import android.util.Xml
import com.audiostream.ai.data.local.entity.FeedSourceEntity
import com.audiostream.ai.data.local.entity.MediaItemEntity
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID

data class ParsedPodcastFeed(
    val source: FeedSourceEntity,
    val episodes: List<MediaItemEntity>
)

data class OpmlFeedEntry(
    val title: String,
    val xmlUrl: String
)

class PodcastRssParser {

    fun parseRss(
        inputStream: InputStream,
        feedUrl: String,
        existingSourceId: String? = null,
        parserProvider: () -> XmlPullParser = { createDefaultParser() }
    ): ParsedPodcastFeed {
        val parser = parserProvider()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(inputStream, null)

        val sourceId = existingSourceId ?: UUID.nameUUIDFromBytes(feedUrl.toByteArray()).toString()
        var feedTitle: String? = null
        var feedAuthor: String? = null
        var feedArtwork: String? = null

        val episodes = mutableListOf<MediaItemEntity>()

        var inChannel = false
        var inItem = false
        var inImage = false

        var itemTitle: String? = null
        var itemGuid: String? = null
        var itemAuthor: String? = null
        var itemArtwork: String? = null
        var itemEnclosureUrl: String? = null
        var itemDurationMs = 0L
        var itemPublishedAt = 0L
        var itemTranscriptUrl: String? = null
        var itemTranscriptMime: String? = null
        var itemTranscriptPriority = Int.MAX_VALUE
        var itemDescription: String? = null
        var itemContentEncoded: String? = null
        var itemItunesSummary: String? = null

        var currentTag: String? = null
        var currentNamespace: String? = null

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val name = parser.name?.lowercase(Locale.US) ?: ""
                    val ns = parser.namespace?.lowercase(Locale.US) ?: ""
                    currentTag = name
                    currentNamespace = ns

                    when (name) {
                        "channel" -> inChannel = true
                        "item" -> {
                            inItem = true
                            itemTitle = null
                            itemGuid = null
                            itemAuthor = null
                            itemArtwork = null
                            itemEnclosureUrl = null
                            itemDurationMs = 0L
                            itemPublishedAt = 0L
                            itemTranscriptUrl = null
                            itemTranscriptMime = null
                            itemTranscriptPriority = Int.MAX_VALUE
                            itemDescription = null
                            itemContentEncoded = null
                            itemItunesSummary = null
                        }
                        "image" -> {
                            if (ns.contains("itunes") || parser.getAttributeValue(null, "href") != null) {
                                val href = parser.getAttributeValue(null, "href")
                                if (!href.isNullOrBlank()) {
                                    if (inItem) itemArtwork = href else feedArtwork = href
                                }
                            } else if (!inItem && inChannel) {
                                inImage = true
                            }
                        }
                        "enclosure" -> {
                            if (inItem) {
                                val url = parser.getAttributeValue(null, "url")
                                if (!url.isNullOrBlank()) {
                                    itemEnclosureUrl = url
                                }
                            }
                        }
                        "transcript" -> {
                            if (inItem) {
                                val url = parser.getAttributeValue(null, "url")?.trim()
                                val type = parser.getAttributeValue(null, "type")?.trim()
                                val rel = parser.getAttributeValue(null, "rel")?.trim()
                                if (!url.isNullOrBlank()) {
                                    val priority = transcriptFormatPriority(url, type, rel)
                                    if (priority < itemTranscriptPriority) {
                                        itemTranscriptPriority = priority
                                        itemTranscriptUrl = url
                                        itemTranscriptMime = type
                                    }
                                }
                            }
                        }
                    }
                }

                XmlPullParser.TEXT -> {
                    val text = parser.text?.trim().orEmpty()
                    if (text.isNotEmpty() && currentTag != null) {
                        if (inItem) {
                            when (currentTag) {
                                "title" -> if (itemTitle.isNullOrBlank()) itemTitle = text
                                "guid" -> if (itemGuid.isNullOrBlank()) itemGuid = text
                                "author" -> if (itemAuthor.isNullOrBlank()) itemAuthor = text
                                "duration" -> if (currentNamespace?.contains("itunes") == true || itemDurationMs == 0L) {
                                    itemDurationMs = parseDurationMs(text)
                                }
                                "pubdate" -> itemPublishedAt = parsePubDate(text)
                                "description" -> if (itemDescription.isNullOrBlank()) itemDescription = text
                                "encoded" -> if (itemContentEncoded.isNullOrBlank()) itemContentEncoded = text
                                "summary" -> if (itemItunesSummary.isNullOrBlank()) itemItunesSummary = text
                            }
                        } else if (inChannel) {
                            when (currentTag) {
                                "title" -> if (!inImage && feedTitle.isNullOrBlank()) feedTitle = text
                                "author" -> if (feedAuthor.isNullOrBlank()) feedAuthor = text
                                "url" -> if (inImage && feedArtwork.isNullOrBlank()) feedArtwork = text
                            }
                        }
                    }
                }

                XmlPullParser.END_TAG -> {
                    val name = parser.name?.lowercase(Locale.US) ?: ""
                    when (name) {
                        "image" -> inImage = false
                        "item" -> {
                            if (inItem && !itemEnclosureUrl.isNullOrBlank()) {
                                val stableId = UUID.nameUUIDFromBytes(
                                    "${sourceId}|${itemGuid ?: itemEnclosureUrl}".toByteArray()
                                ).toString()
                                val rawNotes = listOfNotNull(itemContentEncoded, itemDescription, itemItunesSummary)
                                    .maxByOrNull { it.length }
                                val cleanedDescription = rawNotes
                                    ?.let { cleanHtmlDescription(it) }
                                    ?.takeIf { it.isNotBlank() }
                                episodes.add(
                                    MediaItemEntity(
                                        id = stableId,
                                        sourceId = sourceId,
                                        type = MediaItemEntity.TYPE_PODCAST,
                                        title = itemTitle?.takeIf { it.isNotBlank() } ?: "Untitled Episode",
                                        author = itemAuthor ?: feedAuthor ?: feedTitle ?: "Podcast",
                                        artworkUrl = itemArtwork ?: feedArtwork,
                                        durationMs = itemDurationMs,
                                        publishedAt = if (itemPublishedAt > 0L) itemPublishedAt else System.currentTimeMillis(),
                                        remoteUrl = itemEnclosureUrl,
                                        transcriptUrl = itemTranscriptUrl,
                                        transcriptMimeType = itemTranscriptMime,
                                        description = cleanedDescription
                                    )
                                )
                            }
                            inItem = false
                        }
                        "channel" -> inChannel = false
                    }
                    currentTag = null
                    currentNamespace = null
                }
            }
            eventType = parser.next()
        }

        val source = FeedSourceEntity(
            id = sourceId,
            type = FeedSourceEntity.TYPE_PODCAST_RSS,
            title = feedTitle?.takeIf { it.isNotBlank() } ?: feedUrl,
            url = feedUrl,
            artworkUrl = feedArtwork,
            lastSyncedAt = System.currentTimeMillis()
        )
        return ParsedPodcastFeed(source = source, episodes = episodes)
    }

    fun parseOpml(
        inputStream: InputStream,
        parserProvider: () -> XmlPullParser = { createDefaultParser() }
    ): List<OpmlFeedEntry> {
        val parser = parserProvider()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(inputStream, null)

        val entries = mutableListOf<OpmlFeedEntry>()
        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            if (eventType == XmlPullParser.START_TAG && parser.name.equals("outline", ignoreCase = true)) {
                val xmlUrl = parser.getAttributeValue(null, "xmlUrl")
                if (!xmlUrl.isNullOrBlank()) {
                    val title = parser.getAttributeValue(null, "text")
                        ?: parser.getAttributeValue(null, "title")
                        ?: xmlUrl
                    entries.add(OpmlFeedEntry(title = title, xmlUrl = xmlUrl))
                }
            }
            eventType = parser.next()
        }
        return entries
    }

    companion object {
        private val DATE_PATTERNS = listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "dd MMM yyyy HH:mm:ss Z",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss'Z'"
        )

        private fun createDefaultParser(): XmlPullParser {
            return try {
                Xml.newPullParser()
            } catch (_: Throwable) {
                XmlPullParserFactory.newInstance().newPullParser()
            }
        }

        fun parseDurationMs(raw: String): Long {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return 0L
            val parts = trimmed.split(":")
            return try {
                when (parts.size) {
                    1 -> parts[0].toLong() * 1000L
                    2 -> (parts[0].toLong() * 60L + parts[1].toLong()) * 1000L
                    3 -> (parts[0].toLong() * 3600L + parts[1].toLong() * 60L + parts[2].toLong()) * 1000L
                    else -> 0L
                }
            } catch (_: NumberFormatException) {
                0L
            }
        }

        fun parsePubDate(raw: String): Long {
            val trimmed = raw.trim()
            for (pattern in DATE_PATTERNS) {
                try {
                    val formatter = SimpleDateFormat(pattern, Locale.US)
                    val parsed = formatter.parse(trimmed)
                    if (parsed != null) return parsed.time
                } catch (_: Exception) {
                    // Try next pattern
                }
            }
            return 0L
        }

        /**
         * Ranks Podcasting 2.0 transcript formats (lower = better).
         * Returns Int.MAX_VALUE for untimestamped formats (plain text / HTML) that cannot
         * be used for timestamp-accurate ad skipping.
         */
        internal fun transcriptFormatPriority(url: String, mimeType: String?, rel: String?): Int {
            val mime = mimeType?.lowercase(Locale.US).orEmpty()
            val lowerUrl = url.substringBefore('?').lowercase(Locale.US)
            val captionBonus = if (rel.equals("captions", ignoreCase = true)) 0 else 1

            return when {
                mime.contains("vtt") || lowerUrl.endsWith(".vtt") -> 10 + captionBonus
                mime.contains("srt") || mime.contains("subrip") || lowerUrl.endsWith(".srt") -> 20 + captionBonus
                mime.contains("json") || lowerUrl.endsWith(".json") -> 30 + captionBonus
                else -> Int.MAX_VALUE
            }
        }

        fun cleanHtmlDescription(raw: String): String {
            return raw
                .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("""</(p|div|li|h[1-6])>""", RegexOption.IGNORE_CASE), "\n\n")
                .replace(Regex("""<li[^>]*>""", RegexOption.IGNORE_CASE), "• ")
                .replace(Regex("""<[^>]+>"""), "")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&#8217;", "'")
                .replace("&#8220;", "\"")
                .replace("&#8221;", "\"")
                .replace("&#8211;", "–")
                .replace("&#8212;", "—")
                .replace(Regex("""[ \t]+\n"""), "\n")
                .replace(Regex("""\n{3,}"""), "\n\n")
                .trim()
        }
    }
}
