package com.teatime.music.player

import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.util.concurrent.ConcurrentHashMap

/**
 * 动态请求头注册表：
 * 根据单曲 URL / MediaId 在播放时按需注入防盗链 Header（如 Referer / User-Agent / Cookie），
 * 避免不同音源的请求头互相污染。
 */
object StreamHeaderStore {
    private val headersByUrl = ConcurrentHashMap<String, Map<String, String>>()

    fun put(url: String, headers: Map<String, String>) {
        if (headers.isNotEmpty()) {
            headersByUrl[url] = headers
        }
    }

    fun get(url: String): Map<String, String> = headersByUrl[url].orEmpty()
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
 * 后台音频播放服务（Media3 MediaSessionService）：
 * 自动接管通知栏媒体卡片、锁屏封面、蓝牙/耳机线控与系统音频焦点。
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

        val cacheLimitMb = runCatching {
            val container = (application as TeatimeApp).container
            runBlocking { container.appPreferences.preferences.first().streamCacheLimitMb }
        }.getOrDefault(300)

        // HTTP/HTTPS 走 CacheDataSource（边播边缓存 + 动态 Referer/UA），
        // file:///content:// 由外层 DefaultDataSource 直读，不重复占用流缓存空间
        val simpleCache = MediaCacheHolder.getCache(this, cacheLimitMb)
        val cachedHttpFactory = CacheDataSource.Factory()
            .setCache(simpleCache)
            .setUpstreamDataSourceFactory(DynamicHeaderDataSourceFactory())
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val combinedDataSourceFactory = DefaultDataSource.Factory(
            this,
            cachedHttpFactory,
        )

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(combinedDataSourceFactory))
            .setAudioAttributes(audioAttributes, /* handleAudioFocus= */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        mediaSession = MediaSession.Builder(this, player).build()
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
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}
