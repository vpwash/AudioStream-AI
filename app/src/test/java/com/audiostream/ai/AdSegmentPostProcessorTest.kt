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
}
