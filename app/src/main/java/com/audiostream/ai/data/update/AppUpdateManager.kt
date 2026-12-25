package com.audiostream.ai.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.audiostream.ai.BuildConfig
import com.audiostream.ai.data.remote.AppVersionComparator
import com.audiostream.ai.data.remote.GitHubReleaseInfo
import com.audiostream.ai.data.remote.GitHubUpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data class UpToDate(val currentVersion: String) : AppUpdateState
    data class UpdateAvailable(val release: GitHubReleaseInfo) : AppUpdateState
    data class Downloading(val release: GitHubReleaseInfo, val progress: Float) : AppUpdateState
    data class ReadyToInstall(val release: GitHubReleaseInfo, val apkFile: File) : AppUpdateState
    data class NeedsInstallPermission(val release: GitHubReleaseInfo, val apkFile: File) : AppUpdateState
    data class Error(val message: String) : AppUpdateState
}

class AppUpdateManager(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val updateChecker: GitHubUpdateChecker = GitHubUpdateChecker(okHttpClient)
) {
    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    val currentVersionName: String = BuildConfig.VERSION_NAME

    suspend fun checkForUpdates() {
        _state.value = AppUpdateState.Checking
        runCatching {
            val latest = updateChecker.fetchLatestRelease()
            if (latest == null) {
                _state.value = AppUpdateState.Error("No GitHub release with an APK was found yet.")
                return
            }
            if (AppVersionComparator.isNewer(latest.versionName, currentVersionName)) {
                val cachedApk = getApkFile(latest)
                if (cachedApk.exists() && (latest.apkSizeBytes <= 0L || cachedApk.length() == latest.apkSizeBytes)) {
                    _state.value = AppUpdateState.ReadyToInstall(latest, cachedApk)
                } else {
                    _state.value = AppUpdateState.UpdateAvailable(latest)
                }
            } else {
                _state.value = AppUpdateState.UpToDate(currentVersionName)
            }
        }.onFailure { error ->
            _state.value = AppUpdateState.Error(error.message ?: "Failed to check GitHub for updates")
        }
    }

    suspend fun downloadUpdate(release: GitHubReleaseInfo) = withContext(Dispatchers.IO) {
        _state.value = AppUpdateState.Downloading(release, 0f)
        val updatesDir = File(context.cacheDir, UPDATES_DIR_NAME).apply { mkdirs() }
        // Clean up older APKs before downloading
        updatesDir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".apk") || file.name.endsWith(".tmp")) {
                file.delete()
            }
        }

        val destFile = getApkFile(release)
        val tmpFile = File(updatesDir, "${destFile.name}.tmp")

        runCatching {
            val request = Request.Builder()
                .url(release.apkDownloadUrl)
                .header("Accept", "application/octet-stream")
                .header("User-Agent", "AudioStreamAI-Android")
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("APK download failed with HTTP ${response.code}")
                }
                val body = response.body ?: throw IllegalStateException("Empty APK response body")
                val contentLength = body.contentLength().takeIf { it > 0L } ?: release.apkSizeBytes
                var copied = 0L
                var lastReportedPct = -1

                body.byteStream().use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            output.write(buffer, 0, read)
                            copied += read
                            if (contentLength > 0L) {
                                val fraction = (copied.toFloat() / contentLength.toFloat()).coerceIn(0f, 1f)
                                val pct = (fraction * 100f).toInt()
                                if (pct != lastReportedPct) {
                                    lastReportedPct = pct
                                    _state.value = AppUpdateState.Downloading(release, fraction)
                                }
                            }
                        }
                        output.flush()
                    }
                }

                if (contentLength > 0L && copied != contentLength) {
                    tmpFile.delete()
                    throw IllegalStateException("Incomplete APK download ($copied / $contentLength bytes)")
                }
            }

            if (destFile.exists()) destFile.delete()
            if (!tmpFile.renameTo(destFile)) {
                tmpFile.copyTo(destFile, overwrite = true)
                tmpFile.delete()
            }

            _state.value = AppUpdateState.ReadyToInstall(release, destFile)
            installApk(release, destFile)
        }.onFailure { error ->
            tmpFile.delete()
            _state.value = AppUpdateState.Error(error.message ?: "Failed to download update APK")
        }
    }

    fun installDownloadedUpdate() {
        val (release, apkFile) = when (val current = _state.value) {
            is AppUpdateState.ReadyToInstall -> current.release to current.apkFile
            is AppUpdateState.NeedsInstallPermission -> current.release to current.apkFile
            else -> return
        }
        installApk(release, apkFile)
    }

    private fun installApk(release: GitHubReleaseInfo, apkFile: File) {
        if (!apkFile.exists() || apkFile.length() <= 0L) {
            _state.value = AppUpdateState.UpdateAvailable(release)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            _state.value = AppUpdateState.NeedsInstallPermission(release, apkFile)
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(settingsIntent) }
            return
        }

        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            _state.value = AppUpdateState.ReadyToInstall(release, apkFile)
            context.startActivity(installIntent)
        }.onFailure { error ->
            _state.value = AppUpdateState.Error("Unable to launch installer: ${error.message}")
        }
    }

    private fun getApkFile(release: GitHubReleaseInfo): File {
        val updatesDir = File(context.cacheDir, UPDATES_DIR_NAME).apply { mkdirs() }
        val safeName = release.apkName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(updatesDir, safeName.ifBlank { "AudioStreamAI-${release.versionName}.apk" })
    }

    companion object {
        private const val UPDATES_DIR_NAME = "updates"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    }
}
