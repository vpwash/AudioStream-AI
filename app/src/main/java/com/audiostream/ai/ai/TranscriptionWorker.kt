package com.audiostream.ai.ai

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.audiostream.ai.AudioStreamApplication
import com.audiostream.ai.R
import com.audiostream.ai.data.local.entity.MediaItemEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Stage 1 (Background): Decodes downloaded audio to 16kHz mono float PCM in 29-second
 * streaming windows and transcribes offline using sherpa-onnx Whisper into 4-minute
 * overlapping chunks.
 */
class TranscriptionWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val mediaId = inputData.getString(KEY_MEDIA_ID) ?: return@withContext Result.failure()
        val app = applicationContext as AudioStreamApplication
        val mediaDao = app.container.database.mediaDao()
        val chunkDao = app.container.database.transcriptChunkDao()

        val item = mediaDao.getById(mediaId) ?: return@withContext Result.failure()

        // Fast path: fetch free Podcasting 2.0 <podcast:transcript> from RSS without running Whisper on-device
        val rssTranscriptUrl = item.transcriptUrl?.takeIf { it.isNotBlank() }
        if (rssTranscriptUrl != null) {
            mediaDao.updateTranscriptionStatus(mediaId, MediaItemEntity.TRANSCRIPTION_TRANSCRIBING)
            try {
                val rssChunks = app.container.rssTranscriptFetcher.fetchTranscriptChunks(
                    mediaItemId = mediaId,
                    transcriptUrl = rssTranscriptUrl,
                    mimeType = item.transcriptMimeType
                )
                if (rssChunks.isNotEmpty()) {
                    chunkDao.replaceChunks(mediaId, rssChunks)
                    mediaDao.updateTranscriptionStatus(mediaId, MediaItemEntity.TRANSCRIPTION_TRANSCRIBED)
                    mediaDao.updateAdScanStatus(mediaId, MediaItemEntity.AD_SCAN_PENDING)
                    return@withContext Result.success()
                }
            } catch (ce: CancellationException) {
                mediaDao.updateTranscriptionStatus(mediaId, MediaItemEntity.TRANSCRIPTION_PENDING)
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "RSS transcript fetch failed for $mediaId ($rssTranscriptUrl); checking local Whisper fallback", t)
            }
        }

        val localPath = item.localFilePath
        val audioFile = localPath?.let { File(it) }
        if (audioFile == null || !audioFile.exists() || audioFile.length() <= 0L) {
            mediaDao.updateTranscriptionStatus(mediaId, MediaItemEntity.TRANSCRIPTION_FAILED)
            return@withContext Result.failure(
                workDataOf(KEY_ERROR to "No RSS transcript available and episode audio is not downloaded")
            )
        }

        val selectedModel = app.container.preferences.selectedWhisperModel.value
        val modelFiles = app.container.whisperModelManager.getModelFiles(selectedModel)
        if (!modelFiles.allExist()) {
            // Model not downloaded yet (or incomplete); leave transcription pending so user can download & retry
            app.container.whisperModelManager.refreshStates()
            mediaDao.updateTranscriptionStatus(mediaId, MediaItemEntity.TRANSCRIPTION_PENDING)
            return@withContext Result.success()
        }

        ensureNotificationChannel()
        val notificationId = (mediaId.hashCode() and 0x7fffffff) xor 0x3A3A
        mediaDao.updateTranscriptionStatus(mediaId, MediaItemEntity.TRANSCRIPTION_TRANSCRIBING)
        var foregroundActive = runCatching {
            setForeground(createForegroundInfo(notificationId, item.title, 0))
            true
        }.onFailure { error ->
            Log.w(TAG, "Unable to start foreground service for transcription of $mediaId", error)
        }.getOrDefault(false)

        try {
            val decoder = AudioPcmDecoder()
            SherpaWhisperTranscriber(modelFiles = modelFiles).use { transcriber ->
                var lastPct = 0
                val chunks = transcriber.transcribeFileStreaming(
                    mediaItemId = mediaId,
                    audioFile = audioFile,
                    decoder = decoder,
                    onProgress = { fraction ->
                        val pct = (fraction * 100f).toInt().coerceIn(0, 100)
                        if (pct - lastPct >= 5 || pct == 100) {
                            lastPct = pct
                            setProgressAsync(workDataOf("progress" to pct))
                            if (foregroundActive) {
                                runCatching {
                                    setForeground(createForegroundInfo(notificationId, item.title, pct))
                                }.onFailure { foregroundActive = false }
                            }
                        }
                    }
                )
                chunkDao.replaceChunks(mediaId, chunks)
            }

            mediaDao.updateTranscriptionStatus(mediaId, MediaItemEntity.TRANSCRIPTION_TRANSCRIBED)
            mediaDao.updateAdScanStatus(mediaId, MediaItemEntity.AD_SCAN_PENDING)
            Result.success()
        } catch (ce: CancellationException) {
            mediaDao.updateTranscriptionStatus(mediaId, MediaItemEntity.TRANSCRIPTION_PENDING)
            throw ce
        } catch (t: Throwable) {
            val reason = "${t.javaClass.simpleName}: ${t.message ?: "unknown error"}"
            Log.e(TAG, "Transcription failed for mediaId=$mediaId (${audioFile.name}): $reason", t)
            mediaDao.updateTranscriptionStatus(mediaId, MediaItemEntity.TRANSCRIPTION_FAILED)
            Result.failure(workDataOf(KEY_ERROR to reason.take(240)))
        }
    }

    private fun ensureNotificationChannel() {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            applicationContext.getString(R.string.transcription_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)
    }

    private fun createForegroundInfo(notificationId: Int, title: String, progress: Int): ForegroundInfo {
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Transcribing episode (Whisper)")
            .setContentText(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress, progress == 0)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    companion object {
        private const val TAG = "TranscriptionWorker"
        const val KEY_MEDIA_ID = "media_id"
        const val KEY_ERROR = "error"
        private const val CHANNEL_ID = "whisper_transcription"

        fun enqueue(context: Context, mediaId: String) {
            val request = OneTimeWorkRequestBuilder<TranscriptionWorker>()
                .setInputData(workDataOf(KEY_MEDIA_ID to mediaId))
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                "transcribe_$mediaId",
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
