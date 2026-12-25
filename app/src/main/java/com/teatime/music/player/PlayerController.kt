package com.teatime.music.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.teatime.music.data.local.AppPreferences
import com.teatime.music.data.repository.LibraryRepository
import com.teatime.music.domain.model.AudioStream
import com.teatime.music.domain.model.LrcParser
import com.teatime.music.domain.model.LyricLine
import com.teatime.music.domain.model.PlayRepeatMode
import com.teatime.music.domain.model.Track
import com.teatime.music.source.SourceRegistry
import com.teatime.music.source.lyrics.LrclibLyricProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class PlaybackUiState(
    val currentTrack: Track? = null,
    val currentStream: AudioStream? = null,
    val queue: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val repeatMode: PlayRepeatMode = PlayRepeatMode.LIST_LOOP,
    val playbackSpeed: Float = 1.0f,
    val sleepTimerRemainingSec: Int? = null,
    val lyrics: List<LyricLine> = emptyList(),
    val isLoadingLyrics: Boolean = false,
    val lyricOffsetMs: Long = 0L,
    val currentTrackChapters: List<Track> = emptyList(),
    val currentChapterIndex: Int = -1,
    val autoPlayNextChapter: Boolean = true,
    val errorMessage: String? = null,
)

class PlayerController(
    private val context: Context,
    private val sourceRegistry: SourceRegistry,
    private val libraryRepository: LibraryRepository,
    private val appPreferences: AppPreferences,
    private val lyricProvider: LrclibLyricProvider,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var mediaController: MediaController? = null
    private val controllerReady = CompletableDeferred<MediaController>()
    private var progressJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var playJob: Job? = null
    private var lyricJob: Job? = null
    private var chapterJob: Job? = null

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    init {
        connectService()
        scope.launch {
            val prefs = appPreferences.preferences.first()
            _state.update {
                it.copy(
                    repeatMode = prefs.repeatMode,
                    autoPlayNextChapter = prefs.autoPlayNextChapter,
                )
            }
        }
    }

    private fun connectService() {
        scope.launch {
            val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
            val controller = runCatching {
                MediaController.Builder(context, token).buildAsync().await()
            }.getOrNull() ?: return@launch

            mediaController = controller
            controller.addListener(playerListener)
            if (!controllerReady.isCompleted) {
                controllerReady.complete(controller)
            }
            startProgressTicker()
        }
    }

    private suspend fun awaitController(): MediaController =
        mediaController ?: controllerReady.await()

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            _state.update {
                it.copy(
                    isBuffering = playbackState == Player.STATE_BUFFERING,
                    durationMs = mediaController?.duration?.takeIf { d -> d > 0 } ?: it.durationMs,
                )
            }
            if (playbackState == Player.STATE_ENDED) {
                handleTrackEnded()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            _state.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    errorMessage = "播放出错：${error.localizedMessage ?: error.errorCodeName}",
                )
            }
        }
    }

    private fun startProgressTicker() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val controller = mediaController
                if (controller != null && controller.isPlaying) {
                    _state.update {
                        it.copy(
                            positionMs = controller.currentPosition.coerceAtLeast(0L),
                            durationMs = controller.duration.takeIf { d -> d > 0 } ?: it.durationMs,
                        )
                    }
                }
                delay(300L)
            }
        }
    }

    fun playTrack(track: Track, newQueue: List<Track>? = null) {
        playJob?.cancel()
        playJob = scope.launch {
            val resolvedTrack = libraryRepository.getSavedTrackOrOriginal(track)
            val baseQueue = newQueue ?: _state.value.queue.ifEmpty { listOf(resolvedTrack) }
            val finalQueue = if (baseQueue.any { it.uid == resolvedTrack.uid }) {
                baseQueue.map { if (it.uid == resolvedTrack.uid) resolvedTrack else it }
            } else {
                baseQueue + resolvedTrack
            }

            _state.update {
                it.copy(
                    queue = finalQueue,
                    currentIndex = finalQueue.indexOfFirst { t -> t.uid == resolvedTrack.uid },
                    currentTrack = resolvedTrack,
                    isBuffering = true,
                    errorMessage = null,
                    lyrics = emptyList(),
                    isLoadingLyrics = true,
                    lyricOffsetMs = 0L,
                    currentTrackChapters = emptyList(),
                    currentChapterIndex = -1,
                )
            }

            playInternal(resolvedTrack, refreshChapters = true)
        }
    }

    /**
     * 在当前视频的分 P / 合集之间独立切换，不破坏原本的歌单主播放队列。
     */
    fun playChapter(chapter: Track) {
        val chapters = _state.value.currentTrackChapters
        val idx = chapters.indexOfFirst { it.uid == chapter.uid }
        playJob?.cancel()
        playJob = scope.launch {
            val resolvedChapter = libraryRepository.getSavedTrackOrOriginal(chapter)
            _state.update {
                it.copy(
                    currentTrack = resolvedChapter,
                    currentChapterIndex = if (idx >= 0) idx else it.currentChapterIndex,
                    isBuffering = true,
                    errorMessage = null,
                    lyrics = emptyList(),
                    isLoadingLyrics = true,
                    lyricOffsetMs = 0L,
                )
            }
            playInternal(resolvedChapter, refreshChapters = false)
        }
    }

    fun skipNextChapter(): Boolean {
        val current = _state.value
        val chapters = current.currentTrackChapters
        if (chapters.size <= 1) return false
        val nextIdx = current.currentChapterIndex + 1
        if (nextIdx !in chapters.indices) return false
        playChapter(chapters[nextIdx])
        return true
    }

    fun skipPreviousChapter(): Boolean {
        val current = _state.value
        val chapters = current.currentTrackChapters
        if (chapters.size <= 1) return false
        val prevIdx = current.currentChapterIndex - 1
        if (prevIdx !in chapters.indices) return false
        playChapter(chapters[prevIdx])
        return true
    }

    fun setAutoPlayNextChapter(enabled: Boolean) {
        _state.update { it.copy(autoPlayNextChapter = enabled) }
        scope.launch { appPreferences.setAutoPlayNextChapter(enabled) }
    }

    fun playNextInQueue(track: Track) {
        _state.update { current ->
            if (current.queue.isEmpty()) return@update current.copy(queue = listOf(track))
            val mutable = current.queue.filterNot { it.uid == track.uid }.toMutableList()
            val insertIndex = (current.currentIndex + 1).coerceIn(0, mutable.size)
            mutable.add(insertIndex, track)
            current.copy(queue = mutable)
        }
    }

    fun removeFromQueue(trackUid: String) {
        _state.update { current ->
            val updated = current.queue.filterNot { it.uid == trackUid }
            val newIndex = current.currentTrack?.let { cur ->
                updated.indexOfFirst { it.uid == cur.uid }
            } ?: -1
            current.copy(queue = updated, currentIndex = newIndex)
        }
    }

    fun clearQueue() {
        playJob?.cancel()
        lyricJob?.cancel()
        chapterJob?.cancel()
        mediaController?.stop()
        mediaController?.clearMediaItems()
        _state.update {
            it.copy(
                queue = emptyList(),
                currentIndex = -1,
                currentTrack = null,
                currentStream = null,
                isPlaying = false,
                isBuffering = false,
                positionMs = 0L,
                durationMs = 0L,
                lyrics = emptyList(),
                isLoadingLyrics = false,
                currentTrackChapters = emptyList(),
                currentChapterIndex = -1,
            )
        }
    }

    private suspend fun playInternal(track: Track, refreshChapters: Boolean = true) {
        // 1. 优先检查是否已有本地离线下载文件（断网零流量秒播）
        val offlineFile = track.localFilePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        val actualTrack: Track
        val stream: AudioStream
        val playbackUri: Uri
        val useStreamCacheKey: Boolean

        if (offlineFile != null) {
            actualTrack = track
            playbackUri = Uri.fromFile(offlineFile)
            stream = AudioStream(
                url = playbackUri.toString(),
                mimeType = "本地离线文件 (${offlineFile.extension.uppercase()})",
            )
            useStreamCacheKey = false
        } else {
            val result = sourceRegistry.resolveStreamWithFallback(track)
            if (result.isFailure) {
                _state.update {
                    it.copy(
                        isBuffering = false,
                        isPlaying = false,
                        isLoadingLyrics = false,
                        errorMessage = result.exceptionOrNull()?.message ?: "解析音频源失败",
                    )
                }
                return
            }
            val pair = result.getOrThrow()
            actualTrack = pair.first
            stream = pair.second
            StreamHeaderStore.put(stream.url, stream.headers)
            playbackUri = Uri.parse(stream.url)
            useStreamCacheKey = stream.url.startsWith("http://", true) ||
                stream.url.startsWith("https://", true)
        }

        val itemBuilder = MediaItem.Builder()
            .setUri(playbackUri)
            .setMediaId(actualTrack.uid)
            .apply {
                // 使用稳定 uid 作为缓存键，即使 B 站等平台刷新签名 URL 仍能命中边播边缓存
                if (useStreamCacheKey && !stream.url.contains(".m3u8", ignoreCase = true)) {
                    setCustomCacheKey(actualTrack.uid)
                }
            }
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(actualTrack.title)
                    .setArtist(actualTrack.artist)
                    .setAlbumTitle(actualTrack.album)
                    .setArtworkUri(actualTrack.coverUrl?.let { Uri.parse(it) })
                    .build()
            )

        if (actualTrack.trimStartMs > 0L || actualTrack.trimEndMs > actualTrack.trimStartMs) {
            val clipping = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(actualTrack.trimStartMs)
                .apply {
                    if (actualTrack.trimEndMs > actualTrack.trimStartMs) {
                        setEndPositionMs(actualTrack.trimEndMs)
                    }
                }
                .build()
            itemBuilder.setClippingConfiguration(clipping)
        }

        val controller = awaitController()
        controller.setMediaItem(itemBuilder.build())
        controller.setPlaybackSpeed(_state.value.playbackSpeed)
        controller.prepare()
        controller.play()

        _state.update {
            it.copy(
                currentTrack = actualTrack,
                currentStream = stream,
                durationMs = actualTrack.durationMs,
                positionMs = 0L,
                errorMessage = null,
            )
        }

        libraryRepository.recordPlayed(actualTrack)
        fetchLyricsFor(actualTrack)
        if (refreshChapters) {
            fetchChaptersFor(actualTrack)
        }
    }

    private fun fetchChaptersFor(track: Track) {
        chapterJob?.cancel()
        chapterJob = scope.launch {
            val chapters = runCatching {
                sourceRegistry.getSource(track.sourceId)?.getTrackChapters(track).orEmpty()
            }.getOrDefault(emptyList())
            if (_state.value.currentTrack?.uid == track.uid && chapters.size > 1) {
                val trackCid = track.extras["cid"] ?: track.trackId.substringAfter('#', "").ifBlank { null }
                val matchedIdx = chapters.indexOfFirst { ch ->
                    ch.uid == track.uid ||
                        (trackCid != null && ch.extras["cid"] == trackCid)
                }.let { if (it >= 0) it else 0 }
                _state.update {
                    it.copy(
                        currentTrackChapters = chapters,
                        currentChapterIndex = matchedIdx,
                    )
                }
            }
        }
    }

    private fun fetchLyricsFor(track: Track) {
        lyricJob?.cancel()
        lyricJob = scope.launch {
            _state.update { it.copy(isLoadingLyrics = true) }
            // 1. 优先尝试音源自带歌词
            val sourceLrc = runCatching {
                sourceRegistry.getSource(track.sourceId)?.getLyric(track)
            }.getOrNull()

            val finalLrc = if (!sourceLrc.isNullOrBlank()) {
                sourceLrc
            } else if (appPreferences.preferences.first().enableOnlineLyrics) {
                // 2. 音源无歌词时，自动调用免费公共 LRCLIB 匹配同步歌词
                lyricProvider.fetchLyrics(track)
            } else {
                null
            }

            if (_state.value.currentTrack?.uid == track.uid) {
                _state.update {
                    it.copy(
                        lyrics = LrcParser.parse(finalLrc),
                        isLoadingLyrics = false,
                    )
                }
            }
        }
    }

    fun retryFetchLyrics() {
        val current = _state.value.currentTrack ?: return
        fetchLyricsFor(current)
    }

    fun togglePlayPause() {
        val controller = mediaController ?: return
        if (controller.isPlaying) {
            controller.pause()
        } else {
            if (controller.playbackState == Player.STATE_IDLE && _state.value.currentTrack != null) {
                playTrack(_state.value.currentTrack!!, _state.value.queue)
            } else {
                controller.play()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        mediaController?.seekTo(clamped)
        _state.update { it.copy(positionMs = clamped) }
    }

    fun skipNext() {
        val current = _state.value
        if (current.queue.isEmpty()) return
        // 若主队列只有当前这一条多分 P 视频，按“下一首”（含灵动岛/耳机）时自动切下一 P，避免无反应
        if (current.queue.size <= 1 && current.currentTrackChapters.size > 1) {
            if (!skipNextChapter()) {
                playChapter(current.currentTrackChapters.first())
            }
            return
        }
        val nextIndex = when (current.repeatMode) {
            PlayRepeatMode.SHUFFLE -> {
                if (current.queue.size > 1) {
                    current.queue.indices.filterNot { it == current.currentIndex }.random()
                } else {
                    0
                }
            }
            else -> (current.currentIndex + 1) % current.queue.size
        }
        playTrack(current.queue[nextIndex], current.queue)
    }

    fun skipPrevious() {
        val current = _state.value
        if (current.queue.isEmpty()) return
        if (current.positionMs > 4000L) {
            seekTo(0L)
            return
        }
        if (current.queue.size <= 1 && current.currentTrackChapters.size > 1) {
            if (!skipPreviousChapter()) {
                playChapter(current.currentTrackChapters.last())
            }
            return
        }
        val prevIndex = if (current.currentIndex <= 0) current.queue.lastIndex else current.currentIndex - 1
        playTrack(current.queue[prevIndex], current.queue)
    }

    private fun handleTrackEnded() {
        val current = _state.value
        if (current.queue.isEmpty()) return
        when (current.repeatMode) {
            PlayRepeatMode.SINGLE_LOOP -> {
                seekTo(0L)
                mediaController?.play()
            }
            PlayRepeatMode.LIST_LOOP, PlayRepeatMode.SHUFFLE -> {
                // 开启“自动连播下一 P”时优先顺播下一 P，全部分 P 播完后自然跳到队列下一首
                if (current.autoPlayNextChapter && skipNextChapter()) {
                    return
                }
                skipNext()
            }
        }
    }

    fun cycleRepeatMode() {
        val next = when (_state.value.repeatMode) {
            PlayRepeatMode.LIST_LOOP -> PlayRepeatMode.SHUFFLE
            PlayRepeatMode.SHUFFLE -> PlayRepeatMode.SINGLE_LOOP
            PlayRepeatMode.SINGLE_LOOP -> PlayRepeatMode.LIST_LOOP
        }
        _state.update { it.copy(repeatMode = next) }
        scope.launch { appPreferences.setRepeatMode(next) }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        mediaController?.setPlaybackSpeed(clamped)
        _state.update { it.copy(playbackSpeed = clamped) }
    }

    fun adjustLyricOffset(deltaMs: Long) {
        _state.update { it.copy(lyricOffsetMs = it.lyricOffsetMs + deltaMs) }
    }

    fun setSleepTimer(minutes: Int?) {
        sleepTimerJob?.cancel()
        if (minutes == null || minutes <= 0) {
            _state.update { it.copy(sleepTimerRemainingSec = null) }
            return
        }
        sleepTimerJob = scope.launch {
            var remaining = minutes * 60
            while (remaining > 0 && isActive) {
                _state.update { it.copy(sleepTimerRemainingSec = remaining) }
                delay(1000L)
                remaining--
            }
            mediaController?.pause()
            _state.update { it.copy(sleepTimerRemainingSec = null) }
        }
    }

    fun updateCurrentTrackTrim(startMs: Long, endMs: Long) {
        val track = _state.value.currentTrack ?: return
        scope.launch {
            libraryRepository.updateTrim(track, startMs, endMs)
            val updated = track.copy(trimStartMs = startMs, trimEndMs = endMs)
            playTrack(updated, _state.value.queue.map { if (it.uid == updated.uid) updated else it })
        }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }
}
