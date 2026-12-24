package com.audiostream.ai.media

import com.audiostream.ai.data.local.entity.SkipSegmentEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoSkipEvaluatorTest {

    private val segments = listOf(
        SkipSegmentEntity(
            id = 1L,
            mediaItemId = "vid-1",
            startMs = 30_000L,
            endMs = 60_000L,
            source = SkipSegmentEntity.SOURCE_SPONSORBLOCK,
            label = "sponsor",
            isEnabled = true
        ),
        SkipSegmentEntity(
            id = 2L,
            mediaItemId = "vid-1",
            startMs = 90_000L,
            endMs = 120_000L,
            source = SkipSegmentEntity.SOURCE_AICORE_AD,
            label = "host_ad_read",
            isEnabled = false
        )
    )

    @Test
    fun `skips when inside enabled segment past scrub grace window`() {
        val hit = AutoSkipEvaluator.findSegmentToSkip(
            positionMs = 35_000L,
            segments = segments,
            nowMs = 20_000L,
            lastManualScrubTimeMs = 10_000L,
            isTemporarilyDisabled = false
        )
        assertEquals(1L, hit?.id)
    }

    @Test
    fun `does not skip within 5 seconds of manual scrub`() {
        val hit = AutoSkipEvaluator.findSegmentToSkip(
            positionMs = 35_000L,
            segments = segments,
            nowMs = 13_000L,
            lastManualScrubTimeMs = 10_000L,
            isTemporarilyDisabled = false
        )
        assertNull(hit)
    }

    @Test
    fun `does not skip within last 1 second of segment`() {
        val hit = AutoSkipEvaluator.findSegmentToSkip(
            positionMs = 59_500L,
            segments = segments,
            nowMs = 20_000L,
            lastManualScrubTimeMs = 10_000L,
            isTemporarilyDisabled = false
        )
        assertNull(hit)
    }

    @Test
    fun `respects disabled segments and track toggle`() {
        assertNull(
            AutoSkipEvaluator.findSegmentToSkip(
                positionMs = 95_000L,
                segments = segments,
                nowMs = 20_000L,
                lastManualScrubTimeMs = 0L,
                isTemporarilyDisabled = false
            )
        )
        assertNull(
            AutoSkipEvaluator.findSegmentToSkip(
                positionMs = 35_000L,
                segments = segments,
                nowMs = 20_000L,
                lastManualScrubTimeMs = 0L,
                isTemporarilyDisabled = true
            )
        )
    }
}
