package com.audiostream.ai.ai

import android.util.Log
import com.audiostream.ai.data.local.entity.SkipSegmentEntity
import com.audiostream.ai.data.local.entity.TranscriptChunkEntity
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.ExperimentalGenAiApi
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.GenerateContentRequest
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateTypedContentRequest
import com.google.mlkit.genai.schema.annotations.Generable
import com.google.mlkit.genai.schema.annotations.Guide
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.util.Locale

@Generable(description = "List of confirmed advertisements, promotions, or sponsor reads")
data class DetectedAdList(
    @Guide(description = "List of confirmed advertisements, promotions, or sponsor reads")
    val ads: List<DetectedAd> = emptyList()
)

@Generable(description = "Single detected advertisement span inside a transcript chunk")
data class DetectedAd(
    @Guide(description = "Ad start timestamp in seconds from beginning of chunk")
    val startSec: Int = 0,
    @Guide(description = "Ad end timestamp in seconds from beginning of chunk")
    val endSec: Int = 0,
    @Guide(description = "Sponsor brand or promotion type")
    val brandOrReason: String = "host_ad_read"
)

@Generable(description = "Concise episode summary takeaways and chapter markers")
data class GeneratedEpisodeInsights(
    @Guide(description = "Exactly 3 concise key takeaway bullets from the episode")
    val bullets: List<String> = emptyList(),
    @Guide(description = "Ordered topic chapters with start timestamp in seconds")
    val chapters: List<GeneratedChapter> = emptyList()
)

@Generable(description = "Single episode topic chapter marker")
data class GeneratedChapter(
    @Guide(description = "Chapter start timestamp in seconds from the start of the episode")
    val startSec: Int = 0,
    @Guide(description = "Short 3-6 word chapter title")
    val title: String = ""
)

@Serializable
data class AiChapter(
    val startMs: Long,
    val title: String
)

@Serializable
data class EpisodeAiInsights(
    val bullets: List<String> = emptyList(),
    val chapters: List<AiChapter> = emptyList()
) {
    fun toJson(): String = serializerJson.encodeToString(this)

    companion object {
        private val serializerJson = Json { ignoreUnknownKeys = true }

        fun fromJson(raw: String?): EpisodeAiInsights? {
            if (raw.isNullOrBlank()) return null
            return runCatching { serializerJson.decodeFromString<EpisodeAiInsights>(raw) }.getOrNull()
        }
    }
}

enum class AiCoreStatus {
    UNKNOWN,
    AVAILABLE,
    DOWNLOADABLE,
    DOWNLOADING,
    UNAVAILABLE
}

data class RawChunkAdDetection(
    val chunkStartMs: Long,
    val chunkEndMs: Long,
    val startSec: Int,
    val endSec: Int,
    val brandOrReason: String,
    val chunkTextWithTimestamps: String? = null
)

internal data class ParsedChunkLine(
    val startSec: Int,
    val endSec: Int,
    val text: String
)

/**
 * Parses both `[Xs-Ys] text` and legacy `[MM:SS] text` chunk lines and normalizes
 * them into explicit integer-second ranges so small on-device models never have to
 * convert MM:SS to seconds.
 */
object TranscriptTimestampParser {
    private val SECONDS_RANGE_REGEX = Regex("""^\s*\[(\d+)s-(\d+)s]\s*(.*)$""")
    private val LEGACY_MM_SS_REGEX = Regex("""^\s*\[(\d{1,2}):(\d{2})]\s*(.*)$""")

    internal fun parseLines(rawText: String, chunkDurationSec: Int): List<ParsedChunkLine> {
        if (rawText.isBlank()) return emptyList()
        val rawLines = rawText.lines().map { it.trim() }.filter { it.isNotBlank() }
        if (rawLines.isEmpty()) return emptyList()

        val parsed = mutableListOf<Triple<Int, Int?, String>>()
        for (line in rawLines) {
            val secMatch = SECONDS_RANGE_REGEX.matchEntire(line)
            if (secMatch != null) {
                val start = secMatch.groupValues[1].toIntOrNull() ?: continue
                val end = secMatch.groupValues[2].toIntOrNull() ?: continue
                parsed.add(Triple(start, end.coerceAtLeast(start), secMatch.groupValues[3].trim()))
                continue
            }
            val mmssMatch = LEGACY_MM_SS_REGEX.matchEntire(line)
            if (mmssMatch != null) {
                val mins = mmssMatch.groupValues[1].toIntOrNull() ?: continue
                val secs = mmssMatch.groupValues[2].toIntOrNull() ?: continue
                val start = mins * 60 + secs
                parsed.add(Triple(start, null, mmssMatch.groupValues[3].trim()))
            }
        }
        if (parsed.isEmpty()) return emptyList()

        val safeDuration = chunkDurationSec.coerceAtLeast(1)
        return parsed.mapIndexed { idx, (start, explicitEnd, text) ->
            val clampedStart = start.coerceIn(0, safeDuration)
            val inferredEnd = explicitEnd
                ?: parsed.getOrNull(idx + 1)?.first
                ?: safeDuration
            val clampedEnd = inferredEnd.coerceIn(clampedStart, safeDuration)
            ParsedChunkLine(startSec = clampedStart, endSec = clampedEnd, text = text)
        }
    }

    fun normalizeToSecondRanges(rawText: String, chunkDurationSec: Int): String {
        val lines = parseLines(rawText, chunkDurationSec)
        if (lines.isEmpty()) return rawText
        return lines.joinToString(separator = "\n") { line ->
            String.format(Locale.US, "[%ds-%ds] %s", line.startSec, line.endSec, line.text)
        }
    }
}

/**
 * Pure, unit-testable post-processing for Gemini Nano ad detections across overlapping chunks.
 */
object AdSegmentPostProcessor {
    const val MERGE_GAP_THRESHOLD_MS = 5_000L
    const val MIN_DURATION_MS = 10_000L

    private val GENERIC_LABELS = setOf(
        "ad", "ads", "advertisement", "sponsor", "sponsored", "sponsor_read",
        "host_ad_read", "host read", "promo", "promotion", "commercial", "product", "pitch"
    )

    private val COMMERCIAL_CUE_REGEX = Regex(
        pattern = """\b(sponsored by|brought to you|promo code|use code|coupon code|discount|percent off|% off|free trial|free shipping|money[- ]back|sign up|head to|go to|visit|check out|link in the|show notes|episode description|special offer|limited[- ]time|terms apply|support the show|our sponsor|today'?s sponsor|today'?s episode is|this episode is|partnered with|download the app|get started|try it free|first month|dot com)\b|\.[a-z]{2,3}/""",
        option = RegexOption.IGNORE_CASE
    )

    fun process(
        mediaItemId: String,
        rawDetections: List<RawChunkAdDetection>
    ): List<SkipSegmentEntity> {
        if (rawDetections.isEmpty()) return emptyList()

        // 1. Validate, ground against chunk transcript (when available), and convert to absolute timestamps
        val absolute = rawDetections.mapNotNull { raw ->
            if (raw.startSec < 0 || raw.endSec <= raw.startSec) return@mapNotNull null

            val chunkDurationSec = if (raw.chunkEndMs > raw.chunkStartMs) {
                ((raw.chunkEndMs - raw.chunkStartMs) / 1000L).toInt()
            } else {
                Int.MAX_VALUE
            }
            if (raw.startSec >= chunkDurationSec) return@mapNotNull null

            val clampedEndSec = raw.endSec.coerceAtMost(chunkDurationSec)
            if (clampedEndSec <= raw.startSec) return@mapNotNull null

            if (!raw.chunkTextWithTimestamps.isNullOrBlank()) {
                val lines = TranscriptTimestampParser.parseLines(
                    rawText = raw.chunkTextWithTimestamps,
                    chunkDurationSec = chunkDurationSec
                )
                if (lines.isNotEmpty()) {
                    val overlappingText = lines
                        .filter { line -> line.endSec > raw.startSec && line.startSec < clampedEndSec }
                        .joinToString(separator = " ") { it.text }
                    if (overlappingText.isBlank()) return@mapNotNull null
                    if (!hasAdGrounding(overlappingText, raw.brandOrReason)) return@mapNotNull null
                }
            }

            val absStart = (raw.chunkStartMs + raw.startSec * 1000L).coerceAtLeast(0L)
            val absEnd = (raw.chunkStartMs + clampedEndSec * 1000L)
                .coerceAtMost(raw.chunkEndMs.takeIf { it > 0L } ?: Long.MAX_VALUE)
            if (absEnd <= absStart) return@mapNotNull null
            SkipSegmentEntity(
                mediaItemId = mediaItemId,
                startMs = absStart,
                endMs = absEnd,
                source = SkipSegmentEntity.SOURCE_AICORE_AD,
                label = raw.brandOrReason.ifBlank { "host_ad_read" },
                isEnabled = true
            )
        }.sortedBy { it.startMs }

        if (absolute.isEmpty()) return emptyList()

        // 2 & 3. Deduplicate boundary-crossing overlaps and merge segments with gap < 5,000ms
        val merged = mutableListOf<SkipSegmentEntity>()
        var current = absolute.first()
        for (i in 1 until absolute.size) {
            val next = absolute[i]
            val gap = next.startMs - current.endMs
            if (gap < MERGE_GAP_THRESHOLD_MS) {
                current = current.copy(
                    endMs = maxOf(current.endMs, next.endMs),
                    label = if (current.label.isNotBlank()) current.label else next.label
                )
            } else {
                merged.add(current)
                current = next
            }
        }
        merged.add(current)

        // 4. Filter out spurious detections with duration < 10,000ms
        return merged.filter { (it.endMs - it.startMs) >= MIN_DURATION_MS }
    }

    internal fun hasAdGrounding(spanText: String, brandOrReason: String): Boolean {
        if (COMMERCIAL_CUE_REGEX.containsMatchIn(spanText)) return true

        val normalizedBrand = brandOrReason.trim().lowercase(Locale.US)
        if (normalizedBrand.isBlank() || normalizedBrand in GENERIC_LABELS) return false

        val normalizedText = spanText.lowercase(Locale.US)
        val brandTokens = normalizedBrand
            .split(Regex("""[^a-z0-9]+"""))
            .filter { it.length >= 3 && it !in GENERIC_LABELS }
        return brandTokens.any { token -> normalizedText.contains(token) }
    }
}

/**
 * Stage 2 (Foreground ONLY): Uses ML Kit GenAI Prompt API backed by Android AICore Gemini Nano.
 * Never instantiate or call this class from WorkManager or background services.
 */
class AiCoreAdClassifier : Closeable {

    private val model: GenerativeModel = Generation.getClient()

    private val _status = MutableStateFlow(AiCoreStatus.UNKNOWN)
    val status: StateFlow<AiCoreStatus> = _status.asStateFlow()

    private val _downloadProgress = MutableStateFlow(0f)
    val downloadProgress: StateFlow<Float> = _downloadProgress.asStateFlow()

    suspend fun refreshStatus(): AiCoreStatus = withContext(Dispatchers.IO) {
        val mapped = try {
            when (model.checkStatus()) {
                FeatureStatus.AVAILABLE -> AiCoreStatus.AVAILABLE
                FeatureStatus.DOWNLOADABLE -> AiCoreStatus.DOWNLOADABLE
                FeatureStatus.DOWNLOADING -> AiCoreStatus.DOWNLOADING
                else -> AiCoreStatus.UNAVAILABLE
            }
        } catch (_: Throwable) {
            AiCoreStatus.UNAVAILABLE
        }
        _status.value = mapped
        mapped
    }

    suspend fun downloadModelIfNeeded(): AiCoreStatus = withContext(Dispatchers.IO) {
        var totalBytesToDownload = 0L
        try {
            model.download().collect { downloadStatus ->
                when (downloadStatus) {
                    is DownloadStatus.DownloadStarted -> {
                        _status.value = AiCoreStatus.DOWNLOADING
                        totalBytesToDownload = downloadStatus.bytesToDownload.coerceAtLeast(1L)
                        _downloadProgress.value = 0f
                    }
                    is DownloadStatus.DownloadProgress -> {
                        _status.value = AiCoreStatus.DOWNLOADING
                        val total = totalBytesToDownload.coerceAtLeast(1L)
                        _downloadProgress.value =
                            (downloadStatus.totalBytesDownloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                    }
                    is DownloadStatus.DownloadCompleted -> {
                        _downloadProgress.value = 1f
                        _status.value = AiCoreStatus.AVAILABLE
                    }
                    is DownloadStatus.DownloadFailed -> {
                        _status.value = AiCoreStatus.UNAVAILABLE
                    }
                }
            }
        } catch (_: Throwable) {
            _status.value = AiCoreStatus.UNAVAILABLE
        }
        _status.value
    }

    @OptIn(ExperimentalGenAiApi::class)
    suspend fun classifyEpisode(
        mediaItemId: String,
        chunks: List<TranscriptChunkEntity>,
        onChunkProgress: ((Int, Int) -> Unit)? = null
    ): List<SkipSegmentEntity> = withContext(Dispatchers.IO) {
        if (chunks.isEmpty()) return@withContext emptyList()
        val currentStatus = if (_status.value == AiCoreStatus.UNKNOWN) refreshStatus() else _status.value
        if (currentStatus != AiCoreStatus.AVAILABLE) {
            throw IllegalStateException("AICore Gemini Nano is not available (status=$currentStatus)")
        }

        val rawDetections = mutableListOf<RawChunkAdDetection>()
        chunks.forEachIndexed { index, chunk ->
            val chunkDurationSec = ((chunk.endMs - chunk.startMs) / 1000L).toInt().coerceAtLeast(1)
            val normalizedText = TranscriptTimestampParser.normalizeToSecondRanges(
                rawText = chunk.textWithTimestamps,
                chunkDurationSec = chunkDurationSec
            )
            try {
                val prompt = buildPrompt(normalizedText)
                val baseRequest = GenerateContentRequest.Builder(TextPart(prompt)).build()
                val typedRequest = generateTypedContentRequest(baseRequest, DetectedAdList::class)
                val response = model.generateContent(typedRequest)
                val detectedList = response.candidates.firstOrNull()?.response

                detectedList?.ads?.forEach { ad ->
                    rawDetections.add(
                        RawChunkAdDetection(
                            chunkStartMs = chunk.startMs,
                            chunkEndMs = chunk.endMs,
                            startSec = ad.startSec,
                            endSec = ad.endSec,
                            brandOrReason = ad.brandOrReason,
                            chunkTextWithTimestamps = normalizedText
                        )
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "Skipping chunk ${chunk.chunkIndex} for $mediaItemId due to error: ${t.message}")
            }
            onChunkProgress?.invoke(index + 1, chunks.size)
        }

        AdSegmentPostProcessor.process(mediaItemId, rawDetections)
    }

    @OptIn(ExperimentalGenAiApi::class)
    suspend fun generateEpisodeInsights(
        chunks: List<TranscriptChunkEntity>
    ): EpisodeAiInsights = withContext(Dispatchers.IO) {
        if (chunks.isEmpty()) return@withContext EpisodeAiInsights()
        val currentStatus = if (_status.value == AiCoreStatus.UNKNOWN) refreshStatus() else _status.value
        if (currentStatus != AiCoreStatus.AVAILABLE) {
            throw IllegalStateException("AICore Gemini Nano is not available (status=$currentStatus)")
        }

        val digest = buildInsightsDigest(chunks)
        val prompt = buildInsightsPrompt(digest)
        val baseRequest = GenerateContentRequest.Builder(TextPart(prompt)).build()
        val typedRequest = generateTypedContentRequest(baseRequest, GeneratedEpisodeInsights::class)
        val response = model.generateContent(typedRequest)
        val generated = response.candidates.firstOrNull()?.response ?: return@withContext EpisodeAiInsights()

        val bullets = generated.bullets
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .take(5)
        val chapters = generated.chapters
            .filter { it.title.isNotBlank() && it.startSec >= 0 }
            .map { AiChapter(startMs = it.startSec * 1_000L, title = it.title.trim()) }
            .distinctBy { it.startMs }
            .sortedBy { it.startMs }

        EpisodeAiInsights(bullets = bullets, chapters = chapters)
    }

    override fun close() {
        runCatching { model.close() }
    }

    companion object {
        private const val TAG = "AiCoreAdClassifier"

        fun buildPrompt(chunkTextWithTimestamps: String): String {
            return """
                You are an audio editor detecting paid advertisements in a podcast transcript chunk.
                Most chunks contain NO advertisements. If there are no paid ads or sponsor reads, return an empty ads list [].

                Flag ONLY unmistakable paid ads:
                1. Host-read sponsor pitches ("brought to you by", "sponsored by", "use promo code", affiliate URLs like ".com/show").
                2. Pre-recorded commercial breaks selling a product or service.

                NEVER flag:
                - Normal podcast discussion, news, storytelling, interviews, or banter.
                - Casual mentions of brands, products, books, or movies that are not paid ads.
                - Show intros, episode previews, or content warnings.

                Timestamp rules:
                - Each line begins with [Xs-Ys] in integer seconds from the start of this chunk.
                - Set startSec to the EXACT integer X of the first ad line.
                - Set endSec to the EXACT integer Y of the last ad line.
                - Set brandOrReason to the sponsor's name from the transcript.

                Transcript Chunk:
                ""${'"'}
                $chunkTextWithTimestamps
                ""${'"'}
            """.trimIndent()
        }

        fun buildInsightsDigest(chunks: List<TranscriptChunkEntity>, maxChars: Int = 7_500): String {
            if (chunks.isEmpty()) return ""
            val perChunkBudget = (maxChars / chunks.size).coerceAtLeast(250)
            val sb = StringBuilder()
            for (chunk in chunks.sortedBy { it.chunkIndex }) {
                val absStartSec = (chunk.startMs / 1_000L).toInt()
                val header = String.format(
                    Locale.US,
                    "\n[Episode time %d:%02d (%ds)]:\n",
                    absStartSec / 60,
                    absStartSec % 60,
                    absStartSec
                )
                val snippet = chunk.textWithTimestamps.take(perChunkBudget)
                if (sb.length + header.length + snippet.length > maxChars) break
                sb.append(header).append(snippet)
            }
            return sb.toString().trim()
        }

        fun buildInsightsPrompt(digest: String): String {
            return """
                You are an expert podcast editor. Summarize this episode transcript into:
                1. Exactly 3 concise takeaway bullet points capturing the core ideas.
                2. Ordered topic chapters with start timestamps in seconds from episode start (use the provided episode time markers).
                Keep chapter titles short (3-6 words) and ignore sponsor reads.

                Transcript Digest:
                ""${'"'}
                $digest
                ""${'"'}
            """.trimIndent()
        }
    }
}
