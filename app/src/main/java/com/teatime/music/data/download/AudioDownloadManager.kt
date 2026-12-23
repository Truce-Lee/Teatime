package com.teatime.music.data.download

import android.content.Context
import com.teatime.music.data.network.HttpClientProvider
import com.teatime.music.data.repository.LibraryRepository
import com.teatime.music.domain.model.Track
import com.teatime.music.source.SourceRegistry
import com.teatime.music.source.impl.LocalDeviceSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

data class DownloadTaskState(
    val trackUid: String,
    val progress: Float = 0f, // 0f..1f，未知总大小时为 -1f
    val isDownloading: Boolean = false,
    val error: String? = null,
)

/**
 * 单曲离线下载管理器：
 * 使用 OkHttp 携带音源对应的 Referer / User-Agent 流式下载音频至 App 私有离线目录，
 * 下载完成后持久化路径到 Room；播放时优先读取本地离线文件，实现断网零流量秒播。
 */
class AudioDownloadManager(
    private val context: Context,
    private val sourceRegistry: SourceRegistry,
    private val libraryRepository: LibraryRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloadsDir: File
        get() = File(context.filesDir, "offline_downloads").apply {
            if (!exists()) mkdirs()
        }

    private val _tasks = MutableStateFlow<Map<String, DownloadTaskState>>(emptyMap())
    val tasks: StateFlow<Map<String, DownloadTaskState>> = _tasks.asStateFlow()

    fun isTrackDownloaded(track: Track): Boolean {
        val path = track.localFilePath ?: return false
        return File(path).exists()
    }

    fun startDownload(track: Track, onResult: (Result<String>) -> Unit = {}) {
        if (track.sourceId == LocalDeviceSource.SOURCE_ID) {
            onResult(Result.failure(IllegalArgumentException("该曲目已是本机本地音频，无需重复下载")))
            return
        }
        if (_tasks.value[track.uid]?.isDownloading == true) return

        _tasks.update {
            it + (track.uid to DownloadTaskState(trackUid = track.uid, progress = 0f, isDownloading = true))
        }

        scope.launch {
            val result = runCatching {
                val resolved = sourceRegistry.resolveStreamWithFallback(track).getOrThrow()
                val (_, stream) = resolved

                if (stream.url.contains(".m3u8", ignoreCase = true) ||
                    stream.mimeType?.contains("mpegurl", ignoreCase = true) == true
                ) {
                    error("暂不支持 HLS (.m3u8) 切片流离线下载")
                }

                val ext = inferExtension(stream.url, stream.mimeType)
                val safeName = sha1Short(track.uid)
                val partFile = File(downloadsDir, "$safeName.$ext.part")
                val finalFile = File(downloadsDir, "$safeName.$ext")

                val request = Request.Builder()
                    .url(stream.url)
                    .apply {
                        stream.headers.forEach { (k, v) -> header(k, v) }
                    }
                    .build()

                HttpClientProvider.client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) error("下载失败 HTTP ${response.code}")
                    val body = response.body ?: error("响应体为空")
                    val totalBytes = body.contentLength()
                    var downloadedBytes = 0L
                    var lastReportTime = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                downloadedBytes += read

                                val now = System.currentTimeMillis()
                                if (now - lastReportTime >= 150L) {
                                    lastReportTime = now
                                    val progress = if (totalBytes > 0L) {
                                        (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                    } else {
                                        -1f
                                    }
                                    _tasks.update { current ->
                                        current + (track.uid to DownloadTaskState(
                                            trackUid = track.uid,
                                            progress = progress,
                                            isDownloading = true,
                                        ))
                                    }
                                }
                            }
                            output.flush()
                        }
                    }

                    if (finalFile.exists()) finalFile.delete()
                    if (!partFile.renameTo(finalFile)) {
                        partFile.copyTo(finalFile, overwrite = true)
                        partFile.delete()
                    }

                    val finalSize = finalFile.length()
                    libraryRepository.saveDownloadRecord(track, finalFile.absolutePath, finalSize)
                    "已离线下载：${track.title}"
                }
            }

            _tasks.update { current ->
                if (result.isSuccess) {
                    current - track.uid
                } else {
                    current + (track.uid to DownloadTaskState(
                        trackUid = track.uid,
                        progress = 0f,
                        isDownloading = false,
                        error = result.exceptionOrNull()?.localizedMessage,
                    ))
                }
            }

            withContext(Dispatchers.Main.immediate) {
                onResult(result)
            }
        }
    }

    suspend fun deleteDownload(track: Track) = withContext(Dispatchers.IO) {
        val saved = libraryRepository.getSavedTrackOrOriginal(track)
        saved.localFilePath?.let { path ->
            runCatching { File(path).delete() }
        }
        libraryRepository.clearDownloadRecord(track.uid)
    }

    suspend fun clearAllDownloads() = withContext(Dispatchers.IO) {
        val all = libraryRepository.getAllDownloadedTracksOnce()
        all.forEach { track ->
            track.localFilePath?.let { path -> runCatching { File(path).delete() } }
        }
        runCatching { downloadsDir.listFiles()?.forEach { it.delete() } }
        libraryRepository.clearAllDownloadRecords()
    }

    suspend fun getTotalDownloadedBytes(): Long = withContext(Dispatchers.IO) {
        if (!downloadsDir.exists()) return@withContext 0L
        downloadsDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") }
            ?.sumOf { it.length() }
            ?: 0L
    }

    private fun inferExtension(url: String, mimeType: String?): String {
        val cleanPath = url.substringBefore('?').lowercase()
        val mime = mimeType?.lowercase().orEmpty()
        return when {
            mime.contains("flac") || cleanPath.endsWith(".flac") -> "flac"
            mime.contains("mpeg") || cleanPath.endsWith(".mp3") -> "mp3"
            mime.contains("ogg") || cleanPath.endsWith(".ogg") -> "ogg"
            mime.contains("wav") || cleanPath.endsWith(".wav") -> "wav"
            cleanPath.endsWith(".m4s") || cleanPath.endsWith(".m4a") || mime.contains("mp4") -> "m4a"
            else -> "audio"
        }
    }

    private fun sha1Short(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }.take(20)
    }
}
