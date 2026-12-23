package com.teatime.music.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Media3 边播边缓存单例管理器（SimpleCache + LRU 自动淘汰）：
 * 仅缓存在线音频流，与用户主动下载的离线文件物理隔离，支持一键清理与实时容量查询。
 */
@OptIn(UnstableApi::class)
object MediaCacheHolder {
    @Volatile
    private var cacheInstance: SimpleCache? = null
    private var configuredMaxBytes: Long = 300L * 1024L * 1024L

    fun getCache(context: Context, maxLimitMb: Int = 300): SimpleCache {
        val existing = cacheInstance
        if (existing != null) return existing
        return synchronized(this) {
            cacheInstance ?: createCache(context.applicationContext, maxLimitMb).also {
                cacheInstance = it
            }
        }
    }

    private fun createCache(appContext: Context, maxLimitMb: Int): SimpleCache {
        configuredMaxBytes = maxLimitMb.coerceIn(50, 2048).toLong() * 1024L * 1024L
        val cacheDir = File(appContext.cacheDir, "media_stream_cache")
        if (!cacheDir.exists()) cacheDir.mkdirs()
        val evictor = LeastRecentlyUsedCacheEvictor(configuredMaxBytes)
        val dbProvider = StandaloneDatabaseProvider(appContext)
        return SimpleCache(cacheDir, evictor, dbProvider)
    }

    /** 计算当前边播边缓存实际占用字节数 */
    suspend fun getCacheSizeBytes(context: Context): Long = withContext(Dispatchers.IO) {
        val active = cacheInstance
        if (active != null) {
            return@withContext active.cacheSpace
        }
        val dir = File(context.cacheDir, "media_stream_cache")
        if (!dir.exists()) return@withContext 0L
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    /** 安全清理所有边播边缓存条目（无需杀死播放服务） */
    suspend fun clearAllStreamCache(context: Context) = withContext(Dispatchers.IO) {
        val active = cacheInstance
        if (active != null) {
            val keys = active.keys.toList()
            keys.forEach { key ->
                runCatching { active.removeResource(key) }
            }
        } else {
            val dir = File(context.cacheDir, "media_stream_cache")
            runCatching { dir.deleteRecursively() }
        }
    }
}
