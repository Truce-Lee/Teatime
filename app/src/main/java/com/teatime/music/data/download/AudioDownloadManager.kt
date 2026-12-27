package com.teatime.music.data.download

import android.content.Context
import com.teatime.music.attempt
import com.teatime.music.data.network.HttpClientProvider
import com.teatime.music.data.repository.LibraryRepository
import com.teatime.music.domain.model.Track
import com.teatime.music.source.SourceRegistry
import com.teatime.music.source.impl.LocalDeviceSource
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request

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
    context: Context,
    private val sourceRegistry: SourceRegistry,
    private val libraryRepository: LibraryRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val files = OfflineFiles(context.filesDir)
    private val _tasks = MutableStateFlow<Map<String, DownloadTaskState>>(emptyMap())
    val tasks: StateFlow<Map<String, DownloadTaskState>> = _tasks.asStateFlow()
    private val lifecycle = Mutex()
    private val active = mutableMapOf<String, Transfer>()

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            lifecycle.withLock {
                withContext(Dispatchers.IO) {
                    attempt {
                        files.directory.listFiles()?.filter { it.extension == "part" }?.forEach { it.delete() }
                        for (track in libraryRepository.getAllDownloadedTracksOnce()) {
                            if (files.existing(track) == null) libraryRepository.clearDownloadRecord(track.uid)
                        }
                    }.onFailure { android.util.Log.w("OfflineFiles", "下载目录检查失败", it) }
                }
            }
        }
    }

    private class Transfer {
        lateinit var job: Job
        @Volatile var call: Call? = null
        fun cancel() {
            job.cancel()
            call?.cancel()
        }
    }

    fun startDownload(track: Track, onResult: (Result<String>) -> Unit = {}) {
        if (track.isLive || track.sourceId == LocalDeviceSource.SOURCE_ID) {
            onResult(Result.failure(IllegalArgumentException("直播或本机音频不支持离线下载")))
            return
        }
        scope.launch {
            val transfer = Transfer()
            lifecycle.withLock {
                if (track.uid in active) return@launch
                transfer.job = scope.launch(start = CoroutineStart.LAZY) {
                    val result = attempt { download(track, transfer) }
                    withContext(Dispatchers.Main.immediate) { onResult(result) }
                }
                active[track.uid] = transfer
                report(track, 0f)
                transfer.job.invokeOnCompletion {
                    scope.launch {
                        lifecycle.withLock {
                            if (active.remove(track.uid, transfer)) _tasks.update { it - track.uid }
                        }
                    }
                }
                transfer.job.start()
            }
        }
    }

    fun cancelDownload(uid: String) {
        scope.launch { lifecycle.withLock { active[uid]?.cancel() } }
    }

    private fun report(track: Track, progress: Float) {
        _tasks.update { it + (track.uid to DownloadTaskState(track.uid, progress, isDownloading = true)) }
    }

    private suspend fun download(track: Track, transfer: Transfer): String {
        val stream = sourceRegistry.resolveOriginal(track).getOrThrow()
        require(!stream.isAdaptive) { "暂不支持分段流离线下载" }
        val target = files.destination(track, stream)
        val request = Request.Builder().url(stream.url).apply {
            stream.headers.forEach { (key, value) -> header(key, value) }
            sourceRegistry.getSource(track.sourceId)?.authorizedHeaders(stream.url)?.forEach { (key, value) -> header(key, value) }
        }.build()
        val call = HttpClientProvider.client.newCall(request)
        call.timeout().timeout(15, TimeUnit.MINUTES)
        transfer.call = call
        transfer.job.ensureActive()
        call.execute().use { response ->
            check(response.isSuccessful) { "下载失败 HTTP ${response.code}" }
            val body = response.body ?: error("响应体为空")
            val type = body.contentType()?.toString().orEmpty()
            check(!stream.copy(mimeType = type).isAdaptive && !type.startsWith("text/") &&
                !type.contains("json") && response.header("icy-name") == null) { "不是可下载的音频文件" }
            val total = body.contentLength()
            var lastReport = 0L
            files.publish(target) { temp ->
                temp.outputStream().use { output ->
                    copyLimited(body.byteStream(), output, total) { size ->
                        transfer.job.ensureActive()
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 150) {
                            report(track, if (total > 0) size.toFloat() / total else -1f)
                            lastReport = now
                        }
                    }
                }
                transfer.job.ensureActive()
            }
        }
        libraryRepository.saveDownloadRecord(track, target.absolutePath, target.length())
        return "已离线下载：${track.title}"
    }

    suspend fun deleteDownload(track: Track) = withContext(Dispatchers.IO) {
        lifecycle.withLock {
            active[track.uid]?.let { it.cancel(); it.job.join() }
            val saved = libraryRepository.getSavedTrackOrOriginal(track)
            files.existing(saved)?.let { check(it.delete() || !it.exists()) { "无法删除文件" } }
            libraryRepository.clearDownloadRecord(track.uid)
        }
    }

    suspend fun clearAllDownloads() = withContext(Dispatchers.IO) {
        lifecycle.withLock {
            active.values.forEach { it.cancel() }
            active.values.map { it.job }.joinAll()
            files.directory.listFiles()?.filter { it.isFile }?.forEach {
                check(it.delete() || !it.exists()) { "无法删除文件" }
            }
            libraryRepository.clearAllDownloadRecords()
        }
    }

    suspend fun getTotalDownloadedBytes(): Long = withContext(Dispatchers.IO) {
        files.directory.listFiles()?.filter { it.isFile && it.extension != "part" }?.sumOf { it.length() } ?: 0L
    }
}
