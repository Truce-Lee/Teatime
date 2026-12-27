package com.teatime.music.player

import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.teatime.music.TeatimeApp
import com.teatime.music.data.network.HttpClientProvider
import com.teatime.music.domain.model.AudioStream
import com.teatime.music.source.MusicSource
import java.util.concurrent.ConcurrentHashMap

/** ExoPlayer loads one item at a time. Never retain an unbounded history of URL credentials. */
object StreamHeaderStore {
    private data class Active(val stream: AudioStream, val source: MusicSource?, val live: Boolean)
    @Volatile private var current: Active? = null
    fun replace(stream: AudioStream, source: MusicSource?, live: Boolean) {
        current = Active(stream, source, live)
    }
    fun clear() { current = null }
    fun isLive() = current?.live == true
    fun get(url: String): Map<String, String> {
        val item = current?.takeIf { it.stream.url == url } ?: return emptyMap()
        return item.stream.headers + item.source?.authorizedHeaders(url).orEmpty()
    }
}

@OptIn(UnstableApi::class)
class DynamicHeaderDataSourceFactory : DataSource.Factory {
    private val delegateFactory = OkHttpDataSource.Factory(HttpClientProvider.client)

    override fun createDataSource(): DataSource {
        val delegate = delegateFactory.createDataSource()
        return object : DataSource {
            override fun addTransferListener(transferListener: TransferListener) {
                delegate.addTransferListener(transferListener)
            }

            override fun open(dataSpec: DataSpec): Long {
                val extraHeaders = StreamHeaderStore.get(dataSpec.uri.toString())
                val mergedSpec = if (extraHeaders.isNotEmpty()) {
                    dataSpec.withAdditionalHeaders(extraHeaders)
                } else {
                    dataSpec
                }
                return delegate.open(mergedSpec)
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                delegate.read(buffer, offset, length)

            override fun getUri() = delegate.uri

            override fun getResponseHeaders(): Map<String, List<String>> =
                delegate.responseHeaders

            override fun close() = delegate.close()
        }
    }
}

/**
 * 自定义 ForwardingPlayer：
 * 由于队列与动态流解析由 PlayerController 托管（ExoPlayer 每次只装载当前曲目 1 个 MediaItem），
 * 默认 ExoPlayer 会将 hasNextMediaItem() 报为 false，导致小米 HyperOS 灵动岛/超级岛、
 * 系统锁屏通知栏与蓝牙线控上的“上一首/下一首”按钮置灰或点击无效。
 * 通过此包装器向 MediaSession 持续暴露上下首可用命令并桥接回 PlayerController。
 */
@OptIn(UnstableApi::class)
private class TeatimeSessionPlayer(
    player: Player,
    private val onSkipNext: () -> Unit,
    private val onSkipPrevious: () -> Unit,
) : ForwardingPlayer(player) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listenerMap = ConcurrentHashMap<Player.Listener, Player.Listener>()

    private fun enrichCommands(base: Player.Commands): Player.Commands =
        base.buildUpon()
            .addAll(
                Player.COMMAND_SEEK_TO_NEXT,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_PREVIOUS,
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            )
            .build()

    override fun getAvailableCommands(): Player.Commands =
        enrichCommands(super.getAvailableCommands())

    override fun isCommandAvailable(command: Int): Boolean =
        when (command) {
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            -> true
            else -> super.isCommandAvailable(command)
        }

    override fun hasNextMediaItem(): Boolean = true

    override fun hasPreviousMediaItem(): Boolean = true

    override fun seekToNext() {
        mainHandler.post { onSkipNext() }
    }

    override fun seekToNextMediaItem() {
        mainHandler.post { onSkipNext() }
    }

    override fun seekToPrevious() {
        mainHandler.post { onSkipPrevious() }
    }

    override fun seekToPreviousMediaItem() {
        mainHandler.post { onSkipPrevious() }
    }

    override fun addListener(listener: Player.Listener) {
        val wrapper = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                listener.onEvents(this@TeatimeSessionPlayer, events)
            }

            override fun onAvailableCommandsChanged(availableCommands: Player.Commands) {
                listener.onAvailableCommandsChanged(enrichCommands(availableCommands))
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                listener.onIsPlayingChanged(isPlaying)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                listener.onPlaybackStateChanged(playbackState)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                listener.onPlayWhenReadyChanged(playWhenReady, reason)
            }

            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                listener.onMediaItemTransition(mediaItem, reason)
            }

            override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) {
                listener.onMediaMetadataChanged(mediaMetadata)
            }

            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                listener.onTimelineChanged(timeline, reason)
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                listener.onPositionDiscontinuity(oldPosition, newPosition, reason)
            }

            override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) {
                listener.onPlaybackParametersChanged(playbackParameters)
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                listener.onPlayerError(error)
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                listener.onRepeatModeChanged(repeatMode)
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                listener.onShuffleModeEnabledChanged(shuffleModeEnabled)
            }

            override fun onIsLoadingChanged(isLoading: Boolean) {
                listener.onIsLoadingChanged(isLoading)
            }
        }
        listenerMap[listener] = wrapper
        super.addListener(wrapper)
    }

    override fun removeListener(listener: Player.Listener) {
        val wrapper = listenerMap.remove(listener) ?: listener
        super.removeListener(wrapper)
    }
}

/**
 * 后台音频播放服务（Media3 MediaSessionService）：
 * 自动接管小米灵动岛/超级岛、通知栏媒体卡片、锁屏封面、蓝牙/耳机线控与系统音频焦点。
 */
class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val container = (application as TeatimeApp).container
        val cacheLimitMb = container.cacheLimitMb

        // HTTP/HTTPS 走 CacheDataSource（边播边缓存 + 动态 Referer/UA），
        // file:///content:// 由外层 DefaultDataSource 直读，不重复占用流缓存空间
        val simpleCache = MediaCacheHolder.getCache(this, cacheLimitMb)
        val upstream = DynamicHeaderDataSourceFactory()
        val cachedHttpFactory = CacheDataSource.Factory()
            .setCache(simpleCache)
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val combinedDataSourceFactory = DefaultDataSource.Factory(
            this,
            DataSource.Factory {
                if (StreamHeaderStore.isLive()) upstream.createDataSource() else cachedHttpFactory.createDataSource()
            },
        )

        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(combinedDataSourceFactory))
            .setAudioAttributes(audioAttributes, /* handleAudioFocus= */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        val sessionPlayer = TeatimeSessionPlayer(
            player = exoPlayer,
            onSkipNext = { container.playerController.skipNext() },
            onSkipPrevious = { container.playerController.skipPrevious() },
        )

        mediaSession = MediaSession.Builder(this, sessionPlayer).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        StreamHeaderStore.clear()
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}
