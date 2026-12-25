package com.audiostream.ai.ai

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Decodes compressed audio containers (MP3, M4A/AAC, Opus/WebM) into
 * 16,000 Hz, mono, 32-bit float linear PCM samples using Android MediaExtractor + MediaCodec.
 */
class AudioPcmDecoder {

    /**
     * Streams decoded 16 kHz mono float PCM in fixed-size windows to [onWindow],
     * keeping peak heap usage under ~2 MB even for multi-hour podcasts.
     *
     * @return total number of 16 kHz mono samples decoded across all windows.
     */
    suspend fun decodeTo16kMonoFloatWindows(
        audioFile: File,
        windowSamples: Int = DEFAULT_WINDOW_SAMPLES,
        onWindow: suspend (startMs: Long, endMs: Long, samples: FloatArray, progressFraction: Float) -> Unit
    ): Long = withContext(Dispatchers.IO) {
        require(audioFile.exists()) { "Audio file does not exist: ${audioFile.absolutePath}" }
        require(audioFile.length() > 0L) { "Audio file is empty: ${audioFile.name}" }
        require(windowSamples > 0) { "windowSamples must be > 0" }

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(audioFile.absolutePath)
            val audioTrackIndex = findAudioTrackIndex(extractor)
            require(audioTrackIndex >= 0) { "No audio track found in ${audioFile.name}" }

            extractor.selectTrack(audioTrackIndex)
            val inputFormat = extractor.getTrackFormat(audioTrackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IllegalStateException("Missing MIME type in audio track")

            val durationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                inputFormat.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(0L)
            } else {
                0L
            }
            val sourceSampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                TARGET_SAMPLE_RATE
            }
            val sourceChannels = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else {
                1
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var isInputEos = false
            var isOutputEos = false
            var activeSampleRate = sourceSampleRate
            var activeChannels = sourceChannels
            var activePcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            var resampler = StreamingLinearResampler(activeSampleRate, TARGET_SAMPLE_RATE)
            var eosStallCount = 0

            val accumulator = PcmWindowAccumulator(windowSamples)
            var totalSamples = 0L

            while (!isOutputEos) {
                currentCoroutineContext().ensureActive()

                if (!isInputEos) {
                    val inputIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)
                        if (inputBuffer != null) {
                            inputBuffer.clear()
                            val sampleSize = extractor.readSampleData(inputBuffer, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inputIndex,
                                    0,
                                    0,
                                    0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                isInputEos = true
                            } else {
                                val sampleTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                                codec.queueInputBuffer(
                                    inputIndex,
                                    0,
                                    sampleSize,
                                    sampleTimeUs,
                                    0
                                )
                                extractor.advance()
                            }
                        }
                    }
                }

                val outputIndex = codec.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                when {
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFormat = codec.outputFormat
                        if (newFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            val newRate = newFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            if (newRate > 0 && newRate != activeSampleRate) {
                                activeSampleRate = newRate
                                resampler = StreamingLinearResampler(activeSampleRate, TARGET_SAMPLE_RATE)
                            }
                        }
                        if (newFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            activeChannels = newFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        if (newFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            activePcmEncoding = newFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }
                    outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (isInputEos) {
                            eosStallCount++
                            if (eosStallCount >= MAX_EOS_STALL_ITERATIONS) {
                                isOutputEos = true
                            }
                        }
                    }
                    outputIndex >= 0 -> {
                        eosStallCount = 0
                        val isCodecConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        val outputBuffer = codec.getOutputBuffer(outputIndex)
                        if (!isCodecConfig && outputBuffer != null && bufferInfo.size > 0) {
                            outputBuffer.position(bufferInfo.offset)
                            outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            outputBuffer.order(ByteOrder.LITTLE_ENDIAN)

                            val monoFloats = extractMonoFloats(
                                buffer = outputBuffer,
                                channels = activeChannels.coerceAtLeast(1),
                                encoding = activePcmEncoding
                            )
                            val resampled = resampler.process(monoFloats)
                            if (resampled.isNotEmpty()) {
                                val completedWindows = accumulator.append(resampled)
                                for (window in completedWindows) {
                                    val startMs = (totalSamples * 1000L) / TARGET_SAMPLE_RATE
                                    totalSamples += window.size
                                    val endMs = (totalSamples * 1000L) / TARGET_SAMPLE_RATE
                                    val progress = computeProgress(endMs, durationUs, isFinal = false)
                                    onWindow(startMs, endMs, window, progress)
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outputIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            isOutputEos = true
                        }
                    }
                }
            }

            val tail = accumulator.flush()
            if (tail != null && tail.isNotEmpty()) {
                val startMs = (totalSamples * 1000L) / TARGET_SAMPLE_RATE
                totalSamples += tail.size
                val endMs = (totalSamples * 1000L) / TARGET_SAMPLE_RATE
                onWindow(startMs, endMs, tail, 1f)
            }

            if (totalSamples == 0L) {
                throw IllegalStateException("Decoded 0 audio samples from ${audioFile.name}")
            }
            totalSamples
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    suspend fun decodeTo16kMonoFloat(audioFile: File): FloatArray {
        val outputChunks = mutableListOf<FloatArray>()
        var totalSamples = 0
        decodeTo16kMonoFloatWindows(audioFile) { _, _, samples, _ ->
            outputChunks.add(samples)
            totalSamples += samples.size
        }
        val result = FloatArray(totalSamples)
        var offset = 0
        for (chunk in outputChunks) {
            System.arraycopy(chunk, 0, result, offset, chunk.size)
            offset += chunk.size
        }
        return result
    }

    private fun computeProgress(endMs: Long, durationUs: Long, isFinal: Boolean): Float {
        if (isFinal) return 1f
        if (durationUs <= 0L) return 0f
        val durationMs = durationUs / 1000L
        if (durationMs <= 0L) return 0f
        return (endMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 0.99f)
    }

    private fun findAudioTrackIndex(extractor: MediaExtractor): Int {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return -1
    }

    private fun extractMonoFloats(
        buffer: ByteBuffer,
        channels: Int,
        encoding: Int
    ): FloatArray {
        return when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val floatBuffer = buffer.asFloatBuffer()
                val frames = floatBuffer.remaining() / channels
                val mono = FloatArray(frames)
                for (f in 0 until frames) {
                    var sum = 0f
                    for (c in 0 until channels) {
                        sum += floatBuffer.get()
                    }
                    mono[f] = (sum / channels).coerceIn(-1f, 1f)
                }
                mono
            }
            AudioFormat.ENCODING_PCM_8BIT -> {
                val frames = buffer.remaining() / channels
                val mono = FloatArray(frames)
                for (f in 0 until frames) {
                    var sum = 0f
                    for (c in 0 until channels) {
                        val unsigned = buffer.get().toInt() and 0xFF
                        sum += (unsigned - 128) / 128f
                    }
                    mono[f] = (sum / channels).coerceIn(-1f, 1f)
                }
                mono
            }
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                val bytesPerFrame = 3 * channels
                val frames = buffer.remaining() / bytesPerFrame
                val mono = FloatArray(frames)
                for (f in 0 until frames) {
                    var sum = 0f
                    for (c in 0 until channels) {
                        val b0 = buffer.get().toInt() and 0xFF
                        val b1 = buffer.get().toInt() and 0xFF
                        val b2 = buffer.get().toInt() // signed high byte
                        val sample = (b2 shl 16) or (b1 shl 8) or b0
                        sum += sample / 8_388_608f
                    }
                    mono[f] = (sum / channels).coerceIn(-1f, 1f)
                }
                mono
            }
            AudioFormat.ENCODING_PCM_32BIT -> {
                val intBuffer = buffer.asIntBuffer()
                val frames = intBuffer.remaining() / channels
                val mono = FloatArray(frames)
                for (f in 0 until frames) {
                    var sum = 0f
                    for (c in 0 until channels) {
                        sum += intBuffer.get() / 2_147_483_648f
                    }
                    mono[f] = (sum / channels).coerceIn(-1f, 1f)
                }
                mono
            }
            else -> {
                val shortBuffer = buffer.asShortBuffer()
                val frames = shortBuffer.remaining() / channels
                val mono = FloatArray(frames)
                for (f in 0 until frames) {
                    var sum = 0f
                    for (c in 0 until channels) {
                        sum += shortBuffer.get() / 32768f
                    }
                    mono[f] = (sum / channels).coerceIn(-1f, 1f)
                }
                mono
            }
        }
    }

    companion object {
        const val TARGET_SAMPLE_RATE = 16_000
        const val DEFAULT_WINDOW_SAMPLES = 29 * TARGET_SAMPLE_RATE
        private const val TIMEOUT_US = 10_000L
        private const val MAX_EOS_STALL_ITERATIONS = 500
    }
}

/**
 * Stateful linear resampler that maintains fractional phase and boundary sample
 * continuity across consecutive decoded PCM buffers.
 */
internal class StreamingLinearResampler(
    private val srcRate: Int,
    private val dstRate: Int
) {
    private val ratio: Double = if (srcRate > 0 && dstRate > 0) {
        srcRate.toDouble() / dstRate.toDouble()
    } else {
        1.0
    }
    private var nextSrcPos: Double = 0.0
    private var hasPrevSample: Boolean = false
    private var prevSample: Float = 0f

    fun process(input: FloatArray): FloatArray {
        if (input.isEmpty() || srcRate <= 0 || dstRate <= 0 || srcRate == dstRate) {
            return input
        }
        val estimatedOut = ((input.size - nextSrcPos) / ratio).toInt().coerceAtLeast(0) + 2
        val out = FloatArray(estimatedOut)
        var outCount = 0

        while (nextSrcPos < input.size) {
            val idx = kotlin.math.floor(nextSrcPos).toInt()
            val frac = (nextSrcPos - idx).toFloat()
            val s0 = if (idx < 0) {
                if (hasPrevSample) prevSample else input[0]
            } else {
                input[min(idx, input.lastIndex)]
            }
            val s1 = if (idx + 1 < input.size) {
                input[(idx + 1).coerceAtLeast(0)]
            } else {
                input[input.lastIndex]
            }
            if (outCount == out.size) break
            out[outCount++] = s0 + (s1 - s0) * frac
            nextSrcPos += ratio
        }

        prevSample = input[input.lastIndex]
        hasPrevSample = true
        nextSrcPos -= input.size.toDouble()

        return if (outCount == out.size) out else out.copyOf(outCount)
    }
}

/**
 * Accumulates arbitrary-sized PCM float buffers into fixed-size [windowSamples] windows.
 */
internal class PcmWindowAccumulator(private val windowSamples: Int) {
    private var buffer = FloatArray(windowSamples)
    private var filled = 0

    fun append(samples: FloatArray): List<FloatArray> {
        if (samples.isEmpty()) return emptyList()
        val completed = mutableListOf<FloatArray>()
        var offset = 0
        while (offset < samples.size) {
            val toCopy = min(windowSamples - filled, samples.size - offset)
            System.arraycopy(samples, offset, buffer, filled, toCopy)
            filled += toCopy
            offset += toCopy
            if (filled == windowSamples) {
                completed.add(buffer)
                buffer = FloatArray(windowSamples)
                filled = 0
            }
        }
        return completed
    }

    fun flush(): FloatArray? {
        if (filled == 0) return null
        val tail = buffer.copyOf(filled)
        filled = 0
        return tail
    }
}

