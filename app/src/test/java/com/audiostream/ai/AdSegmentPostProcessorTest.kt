package com.audiostream.ai.ai

import com.audiostream.ai.data.local.entity.SkipSegmentEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdSegmentPostProcessorTest {

    @Test
    fun `deduplicates overlapping chunk detections and merges close gaps`() {
        val raw = listOf(
            // Chunk 0 (0 - 240s): ad from 200s to 235s
            RawChunkAdDetection(
                chunkStartMs = 0L,
                chunkEndMs = 240_000L,
                startSec = 200,
                endSec = 235,
                brandOrReason = "Acme VPN"
            ),
            // Chunk 1 (210s - 450s, 30s overlap): same ad overlapping at 210s..250s
            RawChunkAdDetection(
                chunkStartMs = 210_000L,
                chunkEndMs = 450_000L,
                startSec = 0,
                endSec = 40,
                brandOrReason = "Acme VPN"
            ),
            // Close follow-up ad separated by 3 seconds (253s..275s) -> should merge
            RawChunkAdDetection(
                chunkStartMs = 210_000L,
                chunkEndMs = 450_000L,
                startSec = 43,
                endSec = 65,
                brandOrReason = "Acme Promo"
            )
        )

        val result = AdSegmentPostProcessor.process("ep-1", raw)
        assertEquals(1, result.size)
        assertEquals(200_000L, result[0].startMs)
        assertEquals(275_000L, result[0].endMs)
        assertEquals(SkipSegmentEntity.SOURCE_AICORE_AD, result[0].source)
    }

    @Test
    fun `filters out spurious detections shorter than 10 seconds`() {
        val raw = listOf(
            RawChunkAdDetection(0L, 240_000L, 10, 18, "short-blip"),
            RawChunkAdDetection(0L, 240_000L, 60, 90, "Valid Sponsor")
        )

        val result = AdSegmentPostProcessor.process("ep-2", raw)
        assertEquals(1, result.size)
        assertEquals(60_000L, result[0].startMs)
        assertEquals(90_000L, result[0].endMs)
    }

    @Test
    fun `returns empty list when no valid detections remain`() {
        val raw = listOf(
            RawChunkAdDetection(0L, 240_000L, 30, 30, "zero"),
            RawChunkAdDetection(0L, 240_000L, 50, 55, "too-short")
        )
        assertTrue(AdSegmentPostProcessor.process("ep-3", raw).isEmpty())
    }

    @Test
    fun `normalizes legacy MM_SS timestamps into explicit second ranges`() {
        val legacy = """
            [00:00] Welcome back to the show.
            [01:30] This episode is brought to you by Acme.
            [02:15] Now let's return to the interview.
        """.trimIndent()

        val normalized = TranscriptTimestampParser.normalizeToSecondRanges(legacy, chunkDurationSec = 180)
        assertTrue(normalized.contains("[0s-90s] Welcome back to the show."))
        assertTrue(normalized.contains("[90s-135s] This episode is brought to you by Acme."))
        assertTrue(normalized.contains("[135s-180s] Now let's return to the interview."))
    }

    @Test
    fun `rejects hallucinated ad on normal podcast banter and keeps grounded sponsor read`() {
        val chunkText = """
            [0s-15s] So we walked down to the coffee shop and talked about the game last night.
            [15s-30s] Yeah, that overtime finish was wild, I couldn't believe the referee's call.
            [30s-60s] Today's episode is sponsored by Acme VPN. Use promo code PODCAST for 20 percent off.
            [60s-75s] Anyway, back to our guest's new research paper.
        """.trimIndent()

        val raw = listOf(
            // False positive on normal podcast banter (brand not mentioned, no commercial cues)
            RawChunkAdDetection(
                chunkStartMs = 0L,
                chunkEndMs = 120_000L,
                startSec = 0,
                endSec = 30,
                brandOrReason = "host_ad_read",
                chunkTextWithTimestamps = chunkText
            ),
            // Real sponsor read
            RawChunkAdDetection(
                chunkStartMs = 0L,
                chunkEndMs = 120_000L,
                startSec = 30,
                endSec = 60,
                brandOrReason = "Acme VPN",
                chunkTextWithTimestamps = chunkText
            )
        )

        val result = AdSegmentPostProcessor.process("ep-4", raw)
        assertEquals(1, result.size)
        assertEquals(30_000L, result[0].startMs)
        assertEquals(60_000L, result[0].endMs)
        assertEquals("Acme VPN", result[0].label)
    }
}
