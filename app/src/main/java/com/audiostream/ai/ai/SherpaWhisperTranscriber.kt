package com.audiostream.ai.ai

import com.audiostream.ai.data.local.entity.TranscriptChunkEntity
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.util.Locale
import kotlin.math.min

data class TranscriptLine(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

class SherpaWhisperTranscriber(
    private val modelFiles: WhisperModelFiles,
    private val numThreads: Int = 4
) : Closeable {

    private val recognizer: OfflineRecognizer

    init {
        require(modelFiles.allExist()) { "Whisper model files are missing" }

        val whisperConfig = OfflineWhisperModelConfig(
            encoder = modelFiles.encoder.absolutePath,
            decoder = modelFiles.decoder.absolutePath,
            language = "en",
            task = "transcribe",
            tailPaddings = -1
        )

        val modelConfig = OfflineModelConfig(
            whisper = whisperConfig,
            tokens = modelFiles.tokens.absolutePath,
            numThreads = numThreads,
            provider = "cpu",
            modelType = "whisper"
        )

        val recognizerConfig = OfflineRecognizerConfig(
            featConfig = FeatureConfig(
                sampleRate = SAMPLE_RATE,
                featureDim = 80
            ),
            modelConfig = modelConfig
        )

        recognizer = OfflineRecognizer(config = recognizerConfig)
    }

    suspend fun transcribeToChunks(
        mediaItemId: String,
        samples16kMono: FloatArray,
        onProgress: ((Float) -> Unit)? = null
    ): List<TranscriptChunkEntity> = withContext(Dispatchers.Default) {
        if (samples16kMono.isEmpty()) return@withContext emptyList()

        val windowSamples = WINDOW_DURATION_SEC * SAMPLE_RATE
        val lines = mutableListOf<TranscriptLine>()

        var offset = 0
        while (offset < samples16kMono.size) {
            val end = min(offset + windowSamples, samples16kMono.size)
            val slice = samples16kMono.copyOfRange(offset, end)
            val startMs = (offset.toLong() * 1000L) / SAMPLE_RATE
            val endMs = (end.toLong() * 1000L) / SAMPLE_RATE

            val stream = recognizer.createStream()
            val text = try {
                stream.acceptWaveform(slice, sampleRate = SAMPLE_RATE)
                recognizer.decode(stream)
                recognizer.getResult(stream).text.trim()
            } finally {
                stream.release()
            }

            if (text.isNotBlank()) {
                lines.add(TranscriptLine(startMs = startMs, endMs = endMs, text = text))
            }

            offset = end
            onProgress?.invoke(offset.toFloat() / samples16kMono.size.toFloat())
        }

        groupIntoOverlappingChunks(mediaItemId, lines)
    }

    override fun close() {
        runCatching { recognizer.release() }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val WINDOW_DURATION_SEC = 30
        const val CHUNK_DURATION_MS = 240_000L // 4 minutes
        const val CHUNK_OVERLAP_MS = 30_000L   // 30-second sliding overlap
        const val CHUNK_STRIDE_MS = CHUNK_DURATION_MS - CHUNK_OVERLAP_MS

        fun groupIntoOverlappingChunks(
            mediaItemId: String,
            lines: List<TranscriptLine>
        ): List<TranscriptChunkEntity> {
            if (lines.isEmpty()) return emptyList()
            val totalDurationMs = lines.maxOf { it.endMs }
            val chunks = mutableListOf<TranscriptChunkEntity>()

            var chunkStartMs = 0L
            var chunkIndex = 0
            while (chunkStartMs < totalDurationMs) {
                val chunkEndMs = min(chunkStartMs + CHUNK_DURATION_MS, totalDurationMs)
                val chunkLines = lines.filter { line ->
                    line.endMs > chunkStartMs && line.startMs < chunkEndMs
                }
                if (chunkLines.isNotEmpty()) {
                    val formatted = chunkLines.joinToString(separator = "\n") { line ->
                        val relSec = ((line.startMs - chunkStartMs).coerceAtLeast(0L) / 1000L).toInt()
                        val mins = relSec / 60
                        val secs = relSec % 60
                        String.format(Locale.US, "[%02d:%02d] %s", mins, secs, line.text)
                    }
                    chunks.add(
                        TranscriptChunkEntity(
                            mediaItemId = mediaItemId,
                            chunkIndex = chunkIndex++,
                            startMs = chunkStartMs,
                            endMs = chunkEndMs,
                            textWithTimestamps = formatted
                        )
                    )
                }
                if (chunkEndMs >= totalDurationMs) break
                chunkStartMs += CHUNK_STRIDE_MS
            }
            return chunks
        }
    }
}
