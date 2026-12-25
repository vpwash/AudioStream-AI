package com.audiostream.ai.data.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.audiostream.ai.AudioStreamApplication
import com.audiostream.ai.R
import com.audiostream.ai.ai.TranscriptionWorker
import com.audiostream.ai.data.local.entity.MediaItemEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

class EpisodeDownloadWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val mediaId = inputData.getString(KEY_MEDIA_ID) ?: return@withContext Result.failure()
        val app = applicationContext as AudioStreamApplication
        val mediaDao = app.container.database.mediaDao()
        val item = mediaDao.getById(mediaId) ?: return@withContext Result.failure()

        ensureNotificationChannel()
        val notificationId = mediaId.hashCode() and 0x7fffffff

        val targetDir = app.getExternalFilesDir("podcasts")
            ?: File(app.filesDir, "podcasts")
        if (!targetDir.exists()) targetDir.mkdirs()

        val outputFile = File(targetDir, "$mediaId.mp3")
        val tempFile = File(targetDir, "$mediaId.tmp")

        mediaDao.updateDownloadState(mediaId, MediaItemEntity.DOWNLOAD_DOWNLOADING, null)
        setForeground(createForegroundInfo(notificationId, item.title, 0))

        try {
            val resolvedUrl = if (item.type == MediaItemEntity.TYPE_YOUTUBE) {
                app.container.youTubeRepository.resolveAudioStreamUrl(item.remoteUrl)
            } else {
                item.remoteUrl
            }

            val request = Request.Builder()
                .url(resolvedUrl)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 16) AudioStreamAI/1.0")
                .build()

            app.container.okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Download failed with HTTP ${response.code}")
                }
                val body = response.body ?: throw IllegalStateException("Empty response body")
                val totalBytes = body.contentLength()

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var downloaded = 0L
                        var lastReportedProgress = -1
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (totalBytes > 0L) {
                                val progress = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (progress != lastReportedProgress && (progress - lastReportedProgress >= 5 || progress == 100)) {
                                    lastReportedProgress = progress
                                    setForeground(createForegroundInfo(notificationId, item.title, progress))
                                }
                            }
                        }
                        output.flush()
                    }
                }
            }

            if (outputFile.exists()) outputFile.delete()
            if (!tempFile.renameTo(outputFile)) {
                tempFile.copyTo(outputFile, overwrite = true)
                tempFile.delete()
            }

            mediaDao.updateDownloadState(
                id = mediaId,
                status = MediaItemEntity.DOWNLOAD_DOWNLOADED,
                localFilePath = outputFile.absolutePath,
                downloadedAt = System.currentTimeMillis()
            )

            // Automatically chain offline Whisper transcription
            TranscriptionWorker.enqueue(applicationContext, mediaId)

            // Enforce per-channel and global download deletion policies
            app.container.repository.enforceDeletionPolicyForSource(item.sourceId)

            Result.success()
        } catch (_: Exception) {
            tempFile.delete()
            mediaDao.updateDownloadState(mediaId, MediaItemEntity.DOWNLOAD_FAILED, null)
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    private fun ensureNotificationChannel() {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            applicationContext.getString(R.string.download_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)
    }

    private fun createForegroundInfo(notificationId: Int, title: String, progress: Int): ForegroundInfo {
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading episode")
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
        const val KEY_MEDIA_ID = "media_id"
        private const val CHANNEL_ID = "episode_downloads"

        fun enqueue(context: Context, mediaId: String, wifiOnly: Boolean) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .setRequiresStorageNotLow(true)
                .build()

            val request = OneTimeWorkRequestBuilder<EpisodeDownloadWorker>()
                .setConstraints(constraints)
                .setInputData(workDataOf(KEY_MEDIA_ID to mediaId))
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                "download_$mediaId",
                ExistingWorkPolicy.KEEP,
                request
            )
        }
    }
}
