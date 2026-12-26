package com.audiostream.ai

import com.audiostream.ai.ai.PcmWindowAccumulator
import com.audiostream.ai.ai.SherpaWhisperTranscriber
import com.audiostream.ai.ai.StreamingLinearResampler
import com.audiostream.ai.ai.TranscriptLine
import com.audiostream.ai.ai.WhisperModelFiles
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.math.abs

class TranscriptionPipelineTest {

    @Test
    fun pcmWindowAccumulatorSplitsAndFlushesExactSamples() {
        val accumulator = PcmWindowAccumulator(windowSamples = 4)

        val first = accumulator.append(floatArrayOf(1f, 2f, 3f))
        assertTrue(first.isEmpty())

        val second = accumulator.append(floatArrayOf(4f, 5f, 6f, 7f, 8f, 9f))
        assertEquals(2, second.size)
        assertArrayEquals(floatArrayOf(1f, 2f, 3f, 4f), second[0], 0.0001f)
        assertArrayEquals(floatArrayOf(5f, 6f, 7f, 8f), second[1], 0.0001f)

        val tail = accumulator.flush()
        assertNotNull(tail)
        assertArrayEquals(floatArrayOf(9f), tail!!, 0.0001f)
        assertNull(accumulator.flush())
    }

    @Test
    fun streamingLinearResamplerDownsamples48kTo16kContinuously() {
        val resampler = StreamingLinearResampler(srcRate = 48_000, dstRate = 16_000)

        // Feed 48000 samples (1 second) split into uneven chunks
        val totalInput = FloatArray(48_000) { idx -> idx / 48_000f }
        val chunk1 = resampler.process(totalInput.copyOfRange(0, 10_001))
        val chunk2 = resampler.process(totalInput.copyOfRange(10_001, 27_777))
        val chunk3 = resampler.process(totalInput.copyOfRange(27_777, 48_000))

        val combinedSize = chunk1.size + chunk2.size + chunk3.size
        assertEquals(16_000, combinedSize)

        // Check continuity across chunk boundary
        val boundaryDiff = abs(chunk2.first() - chunk1.last())
        assertTrue("Expected smooth transition across chunks, diff=$boundaryDiff", boundaryDiff < 0.001f)
    }

    @Test
    fun whisperModelFilesRejectsEmptyOrTruncatedFiles() {
        val tempDir = createTempDirectory("whisper-test").toFile()
        try {
            val encoder = File(tempDir, "tiny.en-encoder.int8.onnx").apply { writeBytes(ByteArray(128)) }
            val decoder = File(tempDir, "tiny.en-decoder.int8.onnx").apply { writeBytes(ByteArray(128)) }
            val tokens = File(tempDir, "tiny.en-tokens.txt").apply { writeBytes(ByteArray(128)) }

            val files = WhisperModelFiles(encoder = encoder, decoder = decoder, tokens = tokens)
            assertFalse("Tiny/truncated files should not pass integrity check", files.allExist())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun groupIntoOverlappingChunksPreservesSlidingWindows() {
        val lines = listOf(
            TranscriptLine(startMs = 0L, endMs = 15_000L, text = "Intro line."),
            TranscriptLine(startMs = 105_000L, endMs = 120_000L, text = "Overlap line."),
            TranscriptLine(startMs = 120_000L, endMs = 135_000L, text = "Second chunk line.")
        )

        val chunks = SherpaWhisperTranscriber.groupIntoOverlappingChunks("ep1", lines)
        assertEquals(2, chunks.size)
        assertEquals(0L, chunks[0].startMs)
        assertEquals(120_000L, chunks[0].endMs)
        assertTrue(chunks[0].textWithTimestamps.contains("[0s-15s] Intro line."))
        assertTrue(chunks[0].textWithTimestamps.contains("[105s-120s] Overlap line."))

        assertEquals(100_000L, chunks[1].startMs)
        assertEquals(135_000L, chunks[1].endMs)
        assertTrue(chunks[1].textWithTimestamps.contains("[5s-20s] Overlap line."))
        assertTrue(chunks[1].textWithTimestamps.contains("[20s-35s] Second chunk line."))
    }
}
