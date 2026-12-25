package com.audiostream.ai.ai

import android.content.Context
import com.audiostream.ai.data.local.WhisperModelType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

data class WhisperModelFiles(
    val encoder: File,
    val decoder: File,
    val tokens: File
) {
    fun allExist(): Boolean =
        encoder.exists() && encoder.length() >= MIN_ONNX_BYTES &&
            decoder.exists() && decoder.length() >= MIN_ONNX_BYTES &&
            tokens.exists() && tokens.length() >= MIN_TOKENS_BYTES

    companion object {
        private const val MIN_ONNX_BYTES = 1_000_000L
        private const val MIN_TOKENS_BYTES = 10_000L
    }
}

data class WhisperModelDownloadState(
    val isDownloaded: Boolean = false,
    val isDownloading: Boolean = false,
    val progress: Float = 0f,
    val sizeBytes: Long = 0L,
    val error: String? = null
)

class WhisperModelManager(
    private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    private val baseDir = File(context.filesDir, "whisper-models")

    private val _states = MutableStateFlow(loadInitialStates())
    val states: StateFlow<Map<WhisperModelType, WhisperModelDownloadState>> = _states.asStateFlow()

    fun getModelFiles(model: WhisperModelType): WhisperModelFiles {
        val dir = File(baseDir, model.id)
        val prefix = model.id // e.g., tiny.en or base.en
        return WhisperModelFiles(
            encoder = File(dir, "$prefix-encoder.int8.onnx"),
            decoder = File(dir, "$prefix-decoder.int8.onnx"),
            tokens = File(dir, "$prefix-tokens.txt")
        )
    }

    fun isModelDownloaded(model: WhisperModelType): Boolean = getModelFiles(model).allExist()

    private fun loadInitialStates(): Map<WhisperModelType, WhisperModelDownloadState> {
        return WhisperModelType.entries.associateWith { model ->
            val files = getModelFiles(model)
            val downloaded = files.allExist()
            val bytes = if (downloaded) {
                files.encoder.length() + files.decoder.length() + files.tokens.length()
            } else {
                0L
            }
            WhisperModelDownloadState(isDownloaded = downloaded, sizeBytes = bytes)
        }
    }

    fun refreshStates() {
        _states.value = loadInitialStates()
    }

    suspend fun downloadModel(model: WhisperModelType): Result<WhisperModelFiles> =
        withContext(Dispatchers.IO) {
            val dir = File(baseDir, model.id)
            if (!dir.exists()) dir.mkdirs()

            val targetFiles = getModelFiles(model)
            val repoBaseUrl = when (model) {
                WhisperModelType.TINY_EN ->
                    "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny.en/resolve/main"
                WhisperModelType.BASE_EN ->
                    "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base.en/resolve/main"
            }

            val downloads = listOf(
                "$repoBaseUrl/${targetFiles.encoder.name}" to targetFiles.encoder,
                "$repoBaseUrl/${targetFiles.decoder.name}" to targetFiles.decoder,
                "$repoBaseUrl/${targetFiles.tokens.name}" to targetFiles.tokens
            )

            _states.update { map ->
                map + (model to WhisperModelDownloadState(isDownloading = true, progress = 0f))
            }

            runCatching {
                downloads.forEachIndexed { index, (url, destFile) ->
                    val tmpFile = File(dir, "${destFile.name}.tmp")
                    val request = Request.Builder().url(url).build()
                    okHttpClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            throw IllegalStateException("Failed to download ${destFile.name}: HTTP ${response.code}")
                        }
                        val body = response.body ?: throw IllegalStateException("Empty body for ${destFile.name}")
                        val contentLength = body.contentLength()
                        var copied = 0L
                        body.byteStream().use { input ->
                            FileOutputStream(tmpFile).use { output ->
                                val buffer = ByteArray(16 * 1024)
                                var read: Int
                                while (input.read(buffer).also { read = it } != -1) {
                                    output.write(buffer, 0, read)
                                    copied += read
                                    val fileProgress = if (contentLength > 0L) {
                                        (copied.toFloat() / contentLength).coerceIn(0f, 1f)
                                    } else {
                                        0.5f
                                    }
                                    val overall = (index + fileProgress) / downloads.size.toFloat()
                                    _states.update { map ->
                                        map + (model to WhisperModelDownloadState(
                                            isDownloading = true,
                                            progress = overall
                                        ))
                                    }
                                }
                                output.flush()
                            }
                        }
                        if (contentLength > 0L && copied != contentLength) {
                            tmpFile.delete()
                            throw IllegalStateException(
                                "Incomplete download for ${destFile.name}: got $copied of $contentLength bytes"
                            )
                        }
                    }
                    if (destFile.exists()) destFile.delete()
                    if (!tmpFile.renameTo(destFile)) {
                        tmpFile.copyTo(destFile, overwrite = true)
                        tmpFile.delete()
                    }
                }

                if (!targetFiles.allExist()) {
                    throw IllegalStateException("Downloaded Whisper model files are incomplete or invalid")
                }

                val totalSize = targetFiles.encoder.length() +
                    targetFiles.decoder.length() +
                    targetFiles.tokens.length()
                _states.update { map ->
                    map + (model to WhisperModelDownloadState(
                        isDownloaded = true,
                        isDownloading = false,
                        progress = 1f,
                        sizeBytes = totalSize
                    ))
                }
                targetFiles
            }.onFailure { error ->
                _states.update { map ->
                    map + (model to WhisperModelDownloadState(
                        isDownloaded = false,
                        isDownloading = false,
                        progress = 0f,
                        error = error.message ?: "Download failed"
                    ))
                }
            }
        }

    fun deleteModel(model: WhisperModelType) {
        val dir = File(baseDir, model.id)
        if (dir.exists()) {
            dir.deleteRecursively()
        }
        _states.update { map ->
            map + (model to WhisperModelDownloadState(isDownloaded = false, sizeBytes = 0L))
        }
    }
}
