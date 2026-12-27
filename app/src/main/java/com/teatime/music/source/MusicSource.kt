package com.teatime.music.source

import com.teatime.music.attempt
import com.teatime.music.source.lyrics.LyricQuery
import com.teatime.music.source.lyrics.LyricSource
import com.teatime.music.domain.model.AudioStream
import com.teatime.music.domain.model.Playlist
import com.teatime.music.domain.model.Track
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 统一音源抽象接口（参考 Kazumi 的“壳与源分离”理念）
 * 所有平台（API 源、HTML 规则源、播客 RSS、WebView 嗅探源）均实现此接口。
 */
interface MusicSource {
    val id: String
    val displayName: String
    val description: String
    val supportsAudio: Boolean get() = true
    val lyricsOffline: Boolean get() = false
    val lyricSource: LyricSource? get() = null

    /** 该音源是否支持展开单曲关联的多分 P / 合集 / 章节列表 */
    val supportsChapters: Boolean get() = false

    /** 关键词搜索单曲 */
    suspend fun searchTracks(query: String, page: Int = 1): List<Track>

    /** 关键词搜索合集 / 歌单 / 创作者 */
    suspend fun searchPlaylists(query: String, page: Int = 1): List<Playlist> = emptyList()

    /** 获取歌单 / 合集 / 创作者投稿列表 */
    suspend fun getPlaylistTracks(playlistId: String): List<Track> = emptyList()

    /** 播放前实时解析真实音频直链与防盗链请求头 */
    suspend fun resolveStream(track: Track): AudioStream

    /** Late binding: never copy a user credential into AudioStream or PlaybackUiState. */
    fun authorizedHeaders(url: String): Map<String, String> = emptyMap()

    /** 可选：返回标准 LRC 歌词文本 */
    suspend fun getLyric(track: Track): String? = null

    /** 可选：展开单曲对应的多分 P / 视频合集 / 关联章节 */
    suspend fun getTrackChapters(track: Track): List<Track> = emptyList()
}

data class RegisteredSource(
    val source: MusicSource,
    val enabled: Boolean = true,
    val priority: Int = 0,
    val isCustomRule: Boolean = false,
    val ruleType: String = "builtin", // "builtin" | "html" | "rss" | "js"
)

data class SourceTestResult(
    val success: Boolean,
    val trackCount: Int = 0,
    val latencyMs: Long = 0L,
    val message: String = "",
)

data class TrackSearchOutcome(
    val tracks: List<Track> = emptyList(),
    val errors: Map<String, String> = emptyMap(), // displayName -> errorMessage
)

data class PlaylistSearchOutcome(
    val playlists: List<Playlist> = emptyList(),
    val errors: Map<String, String> = emptyMap(),
)

/**
 * 音源注册表：负责统一调度、启停控制、多源并发搜索及失败自动换源。
 */
class SourceRegistry(private val timeoutMillis: Long = 15_000L) {
    private suspend fun <T> querySource(block: suspend () -> T): Result<T> =
        withTimeoutOrNull(timeoutMillis) { attempt { block() } }
            ?: Result.failure(IllegalStateException("音源请求超时"))

    private val _sources = MutableStateFlow<List<RegisteredSource>>(emptyList())
    val sources: StateFlow<List<RegisteredSource>> = _sources.asStateFlow()

    fun register(
        source: MusicSource,
        enabled: Boolean = true,
        isCustomRule: Boolean = false,
        ruleType: String = if (isCustomRule) "html" else "builtin",
    ) {
        _sources.update { current ->
            require(!isCustomRule || current.none { !it.isCustomRule && it.source.id == source.id }) {
                "插件 ID 与内置音源冲突"
            }
            val filtered = current.filterNot { it.source.id == source.id }
            filtered + RegisteredSource(
                source = source,
                enabled = enabled,
                priority = filtered.size,
                isCustomRule = isCustomRule,
                ruleType = ruleType,
            )
        }
    }

    fun unregister(sourceId: String) {
        _sources.update { current -> current.filterNot { it.source.id == sourceId } }
    }

    fun setEnabled(sourceId: String, enabled: Boolean) {
        _sources.update { current ->
            current.map { if (it.source.id == sourceId) it.copy(enabled = enabled) else it }
        }
    }

    fun getSource(sourceId: String): MusicSource? =
        _sources.value.firstOrNull { it.source.id == sourceId }?.source

    fun lyricSources(): List<LyricSource> = _sources.value.filter { it.enabled }.mapNotNull { it.source.lyricSource }

    fun getEnabledSources(): List<MusicSource> =
        _sources.value
            .filter { it.enabled && it.source.supportsAudio }
            .sortedBy { it.priority }
            .map { it.source }

    /** 多源并发聚合搜索（透出单源错误，避免静默白屏） */
    suspend fun searchAllTracksWithErrors(
        query: String,
        sourceIdFilter: String? = null,
        page: Int = 1,
    ): TrackSearchOutcome = coroutineScope {
        val targets = if (sourceIdFilter != null) {
            getEnabledSources().filter { it.id == sourceIdFilter }
        } else {
            getEnabledSources()
        }
        val results = targets.map { source ->
            async {
                source.displayName to querySource { source.searchTracks(query, page) }
            }
        }.awaitAll()

        val tracks = mutableListOf<Track>()
        val errors = linkedMapOf<String, String>()
        results.forEach { (name, res) ->
            res.onSuccess { tracks.addAll(it) }
                .onFailure { err ->
                    errors[name] = err.localizedMessage?.take(80) ?: "请求失败"
                }
        }
        TrackSearchOutcome(tracks = tracks.distinctBy { it.uid }, errors = errors)
    }

    suspend fun searchAllTracks(
        query: String,
        sourceIdFilter: String? = null,
        page: Int = 1,
    ): List<Track> = searchAllTracksWithErrors(query, sourceIdFilter, page).tracks

    suspend fun searchAllPlaylistsWithErrors(
        query: String,
        sourceIdFilter: String? = null,
        page: Int = 1,
    ): PlaylistSearchOutcome = coroutineScope {
        val targets = if (sourceIdFilter != null) {
            getEnabledSources().filter { it.id == sourceIdFilter }
        } else {
            getEnabledSources()
        }
        val results = targets.map { source ->
            async {
                source.displayName to querySource { source.searchPlaylists(query, page) }
            }
        }.awaitAll()

        val playlists = mutableListOf<Playlist>()
        val errors = linkedMapOf<String, String>()
        results.forEach { (name, res) ->
            res.onSuccess { playlists.addAll(it) }
                .onFailure { err ->
                    errors[name] = err.localizedMessage?.take(80) ?: "请求失败"
                }
        }
        PlaylistSearchOutcome(playlists = playlists.distinctBy { it.sourceId to it.id }, errors = errors)
    }

    suspend fun searchAllPlaylists(
        query: String,
        sourceIdFilter: String? = null,
        page: Int = 1,
    ): List<Playlist> = searchAllPlaylistsWithErrors(query, sourceIdFilter, page).playlists

    /** Downloads never silently replace the user's choice. */
    suspend fun resolveOriginal(track: Track): Result<AudioStream> = querySource {
        val source = getSource(track.sourceId) ?: error("音源未安装：${track.sourceId}")
        source.resolveStream(track)
    }

    suspend fun resolveStreamWithFallback(track: Track): Result<Pair<Track, AudioStream>> {
        val original = resolveOriginal(track)
        original.getOrNull()?.let { return Result.success(track to it) }
        val query = "${track.title} ${track.artist}".trim()
        if (!track.isLive && track.artist.isNotBlank()) {
            for (source in getEnabledSources()) {
                if (source.id == track.sourceId) continue
                val candidate = querySource { source.searchTracks(query, 1) }.getOrNull()
                    ?.firstOrNull { it.sourceId == source.id && track.sameRecording(it) } ?: continue
                val stream = querySource { source.resolveStream(candidate) }.getOrNull() ?: continue
                return Result.success(candidate.copy(trimStartMs = track.trimStartMs, trimEndMs = track.trimEndMs) to stream)
            }
        }
        return Result.failure(IllegalStateException("无法解析音频流：${track.title}", original.exceptionOrNull()))
    }

    /** 查找所有可用音源中的同名候选曲目（供播放页手动“一键换源”使用） */
    suspend fun findAlternatives(track: Track): List<Track> = coroutineScope {
        val query = "${track.title} ${track.artist}".trim()
        getEnabledSources().map { source ->
            async {
                querySource { source.searchTracks(query, page = 1).take(3) }
                    .getOrDefault(emptyList())
            }
        }.awaitAll().flatten().distinctBy { it.uid }
    }

    /** 音源连通性自检：验证搜索接口是否可用并返回耗时与条目数 */
    suspend fun testSource(sourceId: String, keyword: String = "music"): SourceTestResult {
        val source = getSource(sourceId)
            ?: return SourceTestResult(success = false, message = "音源未注册")
        val start = System.currentTimeMillis()
        return querySource {
            val count = if (source.supportsAudio) source.searchTracks(keyword, page = 1).size
                else requireNotNull(source.lyricSource).searchLyrics(LyricQuery(keyword)).size
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            SourceTestResult(
                success = true,
                trackCount = count,
                latencyMs = elapsed,
                message = "正常：返回 $count 条 (${elapsed}ms)",
            )
        }.getOrElse { err ->
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            SourceTestResult(
                success = false,
                latencyMs = elapsed,
                message = "失败 (${elapsed}ms)：${err.localizedMessage ?: "未知错误"}",
            )
        }
    }
}

internal fun Track.sameRecording(other: Track): Boolean {
    if (isLive || other.isLive || artist.isBlank() || title.isBlank()) return false
    if (!title.trim().equals(other.title.trim(), ignoreCase = true) ||
        !artist.trim().equals(other.artist.trim(), ignoreCase = true)) return false
    return durationMs <= 0 || other.durationMs <= 0 || kotlin.math.abs(durationMs - other.durationMs) <= 5000
}
