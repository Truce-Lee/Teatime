package com.teatime.music.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.teatime.music.attempt
import com.teatime.music.data.download.OfflineFiles
import com.teatime.music.data.local.AppPreferences
import com.teatime.music.data.repository.LibraryRepository
import com.teatime.music.domain.model.AudioStream
import com.teatime.music.domain.model.PlayRepeatMode
import com.teatime.music.domain.model.Track
import com.teatime.music.source.SourceRegistry
import com.teatime.music.data.repository.LyricRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PlaybackUiState(
    val currentTrack: Track? = null,
    val currentStream: AudioStream? = null,
    val playlist: PlaybackQueue = PlaybackQueue(),
    val requestedTrack: Track? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val durationMs: Long = 0L,
    val repeatMode: PlayRepeatMode = PlayRepeatMode.LIST_LOOP,
    val playbackSpeed: Float = 1.0f,
    val sleepTimerRemainingSec: Int? = null,
    val currentTrackChapters: List<Track> = emptyList(),
    val currentChapterIndex: Int = -1,
    val autoPlayNextChapter: Boolean = true,
    val errorMessage: String? = null,
) {
    val queue get() = playlist.tracks
}

class PlayerController(
    private val context: Context,
    private val sourceRegistry: SourceRegistry,
    private val libraryRepository: LibraryRepository,
    private val appPreferences: AppPreferences,
    lyricRepository: LyricRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var mediaController: MediaController? = null
    private var connecting: CompletableDeferred<MediaController>? = null
    private var progressJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var playJob: Job? = null
    val lyrics = LyricController(scope, lyricRepository)
    private var chapterJob: Job? = null

    private val _position = MutableStateFlow(0L)
    val position = _position.asStateFlow()

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    init {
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

    private suspend fun awaitController(): MediaController {
        mediaController?.takeIf { it.isConnected }?.let { return it }
        connecting?.let { return it.await() }
        val pending = CompletableDeferred<MediaController>()
        connecting = pending
        // The connection belongs to the application, not the first song request.
        scope.launch {
            try {
                val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
                val controller = MediaController.Builder(context, token).buildAsync().await()
                mediaController = controller
                controller.addListener(playerListener)
                startProgressTicker()
                pending.complete(controller)
            } catch (error: Exception) {
                pending.completeExceptionally(error)
            } finally {
                connecting = null
            }
        }
        return pending.await()
    }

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
            if (playbackState == Player.STATE_ENDED && _state.value.requestedTrack == null) {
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
                    _position.value = controller.currentPosition.coerceAtLeast(0L)
                    _state.update {
                        it.copy(
                            durationMs = controller.duration.takeIf { d -> d > 0 } ?: it.durationMs,
                        )
                    }
                }
                delay(300L)
            }
        }
    }

    fun playTrack(track: Track, newQueue: List<Track>? = null) = request(track, newQueue)

    fun playChapter(chapter: Track) {
        val idx = _state.value.currentTrackChapters.indexOfFirst { it.uid == chapter.uid }
        if (idx >= 0) request(chapter, chapterIndex = idx)
    }

    private fun request(track: Track, newQueue: List<Track>? = null, chapterIndex: Int? = null) {
        playJob?.cancel()
        // Keep the committed song, progress, lyrics and queue until the new stream is ready.
        _state.update { it.copy(requestedTrack = track, errorMessage = null) }
        playJob = scope.launch {
            attempt {
                val saved = libraryRepository.getSavedTrackOrOriginal(track)
                playInternal(saved, newQueue, chapterIndex)
            }.onFailure { error ->
                _state.update { it.copy(requestedTrack = null, errorMessage = error.message ?: "播放失败") }
            }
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
        _state.update { it.copy(playlist = it.playlist.insertNext(track)) }
    }

    fun removeFromQueue(trackUid: String) {
        val old = _state.value.playlist
        val updated = old.remove(trackUid)
        if (old.current?.uid == trackUid) {
            if (updated.tracks.isEmpty()) clearQueue()
            else playTrack(updated.tracks[old.index % updated.tracks.size], updated.tracks)
        } else {
            _state.update { it.copy(playlist = updated) }
        }
    }

    fun clearQueue() {
        playJob?.cancel()
        setSleepTimer(null)
        lyrics.start(null)
        chapterJob?.cancel()
        mediaController?.stop()
        mediaController?.clearMediaItems()
        StreamHeaderStore.clear()
        _position.value = 0L
        _state.update {
            it.copy(
                playlist = PlaybackQueue(),
                requestedTrack = null,
                currentTrack = null,
                currentStream = null,
                isPlaying = false,
                isBuffering = false,
                durationMs = 0L,
                currentTrackChapters = emptyList(),
                currentChapterIndex = -1,
            )
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private suspend fun playInternal(track: Track, newQueue: List<Track>?, chapterIndex: Int?) {
        val offlineFile = withContext(Dispatchers.IO) {
            OfflineFiles(context.filesDir).existing(track)
        }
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
            val pair = sourceRegistry.resolveStreamWithFallback(track).getOrThrow()
            actualTrack = pair.first
            stream = pair.second
            playbackUri = stream.url.toUri()
            useStreamCacheKey = stream.url.startsWith("http://", true) ||
                stream.url.startsWith("https://", true)
        }

        val itemBuilder = MediaItem.Builder()
            .setUri(playbackUri)
            .setMediaId(actualTrack.uid)
            .apply {
                // Reuse cached bytes across expiring URLs only for finite progressive streams.
                if (useStreamCacheKey && !stream.isAdaptive && !actualTrack.isLive) {
                    setCustomCacheKey(actualTrack.uid)
                }
            }
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(actualTrack.title)
                    .setArtist(actualTrack.artist)
                    .setAlbumTitle(actualTrack.album)
                    .setArtworkUri(actualTrack.coverUrl?.toUri())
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
        val item = itemBuilder.build()
        currentCoroutineContext().ensureActive()
        StreamHeaderStore.replace(stream, sourceRegistry.getSource(actualTrack.sourceId), actualTrack.isLive)
        controller.setMediaItem(item)
        controller.setPlaybackSpeed(_state.value.playbackSpeed)
        controller.prepare()
        controller.play()
        _position.value = 0L

        _state.update {
            it.copy(
                requestedTrack = null,
                playlist = if (chapterIndex == null) it.playlist.select(track, newQueue) else it.playlist,
                currentTrackChapters = if (chapterIndex == null) emptyList() else it.currentTrackChapters,
                currentChapterIndex = chapterIndex ?: -1,
                currentTrack = actualTrack,
                currentStream = stream,
                durationMs = actualTrack.durationMs,
                errorMessage = null,
            )
        }

        lyrics.start(actualTrack)
        if (chapterIndex == null) fetchChaptersFor(actualTrack)
        attempt { libraryRepository.recordPlayed(actualTrack) }.onFailure {
            _state.update { it.copy(errorMessage = "无法保存播放记录") }
        }
    }

    private fun fetchChaptersFor(track: Track) {
        chapterJob?.cancel()
        chapterJob = scope.launch {
            val chapters = attempt {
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

    fun togglePlayPause() {
        if (_state.value.requestedTrack != null) {
            playJob?.cancel()
            _state.update { it.copy(requestedTrack = null) }
            return
        }
        val controller = mediaController ?: return
        if (!controller.isConnected) {
            _state.value.currentTrack?.let { playTrack(it) }
            return
        }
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
        _position.value = clamped
    }

    fun skipNext() = advance(manual = true)

    private fun advance(manual: Boolean) {
        when (val action = _state.value.advance(manual)) {
            Advance.Stop -> return
            Advance.Replay -> {
                seekTo(0L)
                mediaController?.play()
            }
            is Advance.Chapter -> playChapter(action.track)
            is Advance.Song -> playTrack(action.track)
        }
    }

    fun skipPrevious() {
        val current = _state.value
        if (current.queue.isEmpty()) return
        if (_position.value > 4000L) {
            seekTo(0L)
            return
        }
        if (current.queue.size <= 1 && current.currentTrackChapters.size > 1) {
            if (!skipPreviousChapter()) {
                playChapter(current.currentTrackChapters.last())
            }
            return
        }
        current.playlist.previous()?.let { playTrack(it) }
    }

    private fun handleTrackEnded() = advance(manual = false)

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
            playJob?.cancel()
            mediaController?.pause()
            _state.update { it.copy(sleepTimerRemainingSec = null, requestedTrack = null) }
        }
    }

    fun updateCurrentTrackTrim(startMs: Long, endMs: Long) {
        val track = _state.value.currentTrack ?: return
        scope.launch {
            libraryRepository.updateTrim(track, startMs, endMs)
            val updated = track.copy(trimStartMs = startMs, trimEndMs = endMs)
            val current = _state.value
            if (current.currentTrack?.uid == track.uid && current.requestedTrack == null) {
                if (current.currentChapterIndex >= 0) playChapter(updated) else playTrack(updated)
            }
        }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }
}
