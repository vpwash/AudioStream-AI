package com.audiostream.ai.data.remote

import com.audiostream.ai.ai.SherpaWhisperTranscriber
import com.audiostream.ai.ai.TranscriptLine
import com.audiostream.ai.data.local.entity.TranscriptChunkEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale

/**
 * Fetches and parses Podcasting 2.0 `<podcast:transcript>` files (WebVTT, SRT, or JSON)
 * into timestamped [TranscriptChunkEntity] records ready for AI ad classification without
 * running on-device Whisper.
 */
class RssTranscriptFetcher(
    private val okHttpClient: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchTranscriptChunks(
        mediaItemId: String,
        transcriptUrl: String,
        mimeType: String? = null
    ): List<TranscriptChunkEntity> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(transcriptUrl)
            .header("User-Agent", "AudioStreamAI/1.0")
            .build()

        val rawBody = okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("Transcript fetch failed with HTTP ${response.code}")
            }
            response.body?.string() ?: throw IllegalStateException("Empty transcript response body")
        }

        val effectiveMime = mimeType?.takeIf { it.isNotBlank() }
        parseToChunks(
            mediaItemId = mediaItemId,
            rawContent = rawBody,
            mimeType = effectiveMime,
            url = transcriptUrl
        )
    }

    fun parseToChunks(
        mediaItemId: String,
        rawContent: String,
        mimeType: String? = null,
        url: String? = null
    ): List<TranscriptChunkEntity> {
        val rawLines = parseTranscriptLines(rawContent, mimeType, url)
        if (rawLines.isEmpty()) return emptyList()
        val coalesced = coalesceShortLines(rawLines)
        return SherpaWhisperTranscriber.groupIntoOverlappingChunks(mediaItemId, coalesced)
    }

    internal fun parseTranscriptLines(
        rawContent: String,
        mimeType: String? = null,
        url: String? = null
    ): List<TranscriptLine> {
        val cleaned = rawContent.removePrefix("\uFEFF").trim()
        if (cleaned.isEmpty()) return emptyList()

        val mime = mimeType?.lowercase(Locale.US).orEmpty()
        val lowerUrl = url?.substringBefore('?')?.lowercase(Locale.US).orEmpty()

        return when {
            mime.contains("json") || lowerUrl.endsWith(".json") || cleaned.startsWith("{") || cleaned.startsWith("[") ->
                parseJsonTranscript(cleaned)
            mime.contains("vtt") || lowerUrl.endsWith(".vtt") || cleaned.startsWith("WEBVTT", ignoreCase = true) ->
                parseVttOrSrt(cleaned)
            mime.contains("srt") || mime.contains("subrip") || lowerUrl.endsWith(".srt") || cleaned.contains("-->") ->
                parseVttOrSrt(cleaned)
            else -> emptyList()
        }
    }

    private fun parseVttOrSrt(content: String): List<TranscriptLine> {
        val normalized = content.replace("\r\n", "\n").replace("\r", "\n")
        val blocks = normalized.split(Regex("""\n{2,}"""))
        val result = mutableListOf<TranscriptLine>()

        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            val first = lines.first()
            if (first.startsWith("WEBVTT", ignoreCase = true) ||
                first.startsWith("NOTE", ignoreCase = true) ||
                first.startsWith("STYLE", ignoreCase = true) ||
                first.startsWith("REGION", ignoreCase = true)
            ) {
                continue
            }

            val timeLineIndex = lines.indexOfFirst { it.contains("-->") }
            if (timeLineIndex < 0) continue

            val timeLine = lines[timeLineIndex]
            val match = CUE_TIME_REGEX.find(timeLine) ?: continue
            val startMs = parseTimestampMs(match.groupValues[1]) ?: continue
            val endMs = parseTimestampMs(match.groupValues[2]) ?: continue
            if (endMs <= startMs) continue

            val text = lines.drop(timeLineIndex + 1)
                .joinToString(separator = " ")
                .let { stripMarkup(it) }
                .trim()
            if (text.isNotBlank()) {
                result.add(TranscriptLine(startMs = startMs, endMs = endMs, text = text))
            }
        }
        return result.sortedBy { it.startMs }
    }

    private fun parseJsonTranscript(content: String): List<TranscriptLine> {
        val element = runCatching { json.parseToJsonElement(content) }.getOrNull() ?: return emptyList()
        val segmentsArray: JsonArray = when (element) {
            is JsonArray -> element
            is JsonObject -> element["segments"]?.jsonArray
                ?: element["cues"]?.jsonArray
                ?: element["items"]?.jsonArray
                ?: return emptyList()
            else -> return emptyList()
        }

        val result = mutableListOf<TranscriptLine>()
        for (item in segmentsArray) {
            val obj = runCatching { item.jsonObject }.getOrNull() ?: continue
            val startSec = obj["startTime"]?.jsonPrimitive?.doubleOrNull
                ?: obj["start"]?.jsonPrimitive?.doubleOrNull
                ?: obj["start_time"]?.jsonPrimitive?.doubleOrNull
                ?: continue
            val endSec = obj["endTime"]?.jsonPrimitive?.doubleOrNull
                ?: obj["end"]?.jsonPrimitive?.doubleOrNull
                ?: obj["end_time"]?.jsonPrimitive?.doubleOrNull
                ?: (startSec + 5.0)
            val body = (obj["body"] ?: obj["text"] ?: obj["transcript"])
                ?.jsonPrimitive?.contentOrNull
                ?.let { stripMarkup(it) }
                ?.trim()
                .orEmpty()
            if (body.isBlank()) continue

            val startMs = (startSec * 1000.0).toLong().coerceAtLeast(0L)
            val endMs = (endSec * 1000.0).toLong().coerceAtLeast(startMs + 100L)
            result.add(TranscriptLine(startMs = startMs, endMs = endMs, text = body))
        }
        return result.sortedBy { it.startMs }
    }

    /**
     * Merges short subtitle cues (often 2–4 seconds each) into ~10–15 second lines
     * while preserving exact start/end timestamps and breaking on pauses > 3 seconds.
     */
    internal fun coalesceShortLines(
        lines: List<TranscriptLine>,
        targetWindowMs: Long = TARGET_COALESCE_WINDOW_MS,
        maxGapMs: Long = MAX_COALESCE_GAP_MS
    ): List<TranscriptLine> {
        if (lines.size <= 1) return lines
        val merged = mutableListOf<TranscriptLine>()

        var currentStart = lines.first().startMs
        var currentEnd = lines.first().endMs
        val currentText = StringBuilder(lines.first().text)

        for (i in 1 until lines.size) {
            val next = lines[i]
            val gap = next.startMs - currentEnd
            val combinedDuration = next.endMs - currentStart
            if (gap <= maxGapMs && combinedDuration <= targetWindowMs) {
                currentEnd = maxOf(currentEnd, next.endMs)
                if (currentText.isNotEmpty()) currentText.append(' ')
                currentText.append(next.text)
            } else {
                merged.add(TranscriptLine(currentStart, currentEnd, currentText.toString().trim()))
                currentStart = next.startMs
                currentEnd = next.endMs
                currentText.clear().append(next.text)
            }
        }
        merged.add(TranscriptLine(currentStart, currentEnd, currentText.toString().trim()))
        return merged
    }

    private fun stripMarkup(raw: String): String {
        return raw
            .replace(HTML_OR_VTT_TAG_REGEX, "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(WHITESPACE_REGEX, " ")
    }

    private fun parseTimestampMs(raw: String): Long? {
        val clean = raw.trim().replace(',', '.')
        val parts = clean.split(':')
        return try {
            when (parts.size) {
                2 -> {
                    val mins = parts[0].toLong()
                    val secs = parts[1].toDouble()
                    (mins * 60_000L) + (secs * 1000.0).toLong()
                }
                3 -> {
                    val hours = parts[0].toLong()
                    val mins = parts[1].toLong()
                    val secs = parts[2].toDouble()
                    (hours * 3_600_000L) + (mins * 60_000L) + (secs * 1000.0).toLong()
                }
                else -> null
            }
        } catch (_: NumberFormatException) {
            null
        }
    }

    companion object {
        private const val TARGET_COALESCE_WINDOW_MS = 12_000L
        private const val MAX_COALESCE_GAP_MS = 3_000L
        private val CUE_TIME_REGEX = Regex("""(\d{1,2}:\d{2}(?::\d{2})?(?:[.,]\d{1,3})?)\s*-->\s*(\d{1,2}:\d{2}(?::\d{2})?(?:[.,]\d{1,3})?)""")
        private val HTML_OR_VTT_TAG_REGEX = Regex("""<[^>]+>""")
        private val WHITESPACE_REGEX = Regex("""\s+""")
    }
}
