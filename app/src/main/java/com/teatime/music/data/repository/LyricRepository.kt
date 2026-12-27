package com.teatime.music.data.repository

import com.teatime.music.attempt
import com.teatime.music.data.local.LyricDao
import com.teatime.music.data.local.LyricEntity
import com.teatime.music.data.local.LyricTiming
import com.teatime.music.domain.model.LrcParser
import com.teatime.music.domain.model.LyricDocument
import com.teatime.music.domain.model.MAX_LYRIC_BYTES
import com.teatime.music.domain.model.Track
import com.teatime.music.source.SourceRegistry
import com.teatime.music.source.lyrics.LyricMatch
import com.teatime.music.source.lyrics.LyricQuery
import com.teatime.music.source.lyrics.LyricRanking
import com.teatime.music.source.lyrics.LyricSource
import com.teatime.music.source.lyrics.TrackMetadataParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class LyricResult(
    val document: LyricDocument? = null,
    val origin: String = "",
    val manual: Boolean = false,
    val clipRelative: Boolean = false,
    val choices: List<LyricMatch> = emptyList(),
    val message: String = "",
)

class LyricRepository(
    private val dao: LyricDao,
    private val registry: SourceRegistry,
    private val provider: LyricSource,
    private val online: suspend () -> Boolean,
    private val timeoutMs: Long = 10000,
) {
    private val timingLock = Mutex()
    suspend fun timing(uid: String) = timingLock.withLock { dao.timing(uid) ?: LyricTiming(uid) }
    suspend fun saveTiming(timing: LyricTiming) = timingLock.withLock { dao.saveTiming(timing) }
    suspend fun clearCache() = dao.clearCache()
    suspend fun unbind(uid: String) = dao.unbind(uid)

    private fun providers() = listOf(provider) + registry.lyricSources()

    suspend fun search(query: LyricQuery): List<LyricMatch> = withContext(Dispatchers.IO) {
        check(online()) { "请先在设置中开启在线歌词" }
        require(query.title.isNotBlank()) { "请输入歌名" }
        val results = coroutineScope {
            providers().map { source ->
                async {
                    withTimeoutOrNull(timeoutMs) {
                        attempt {
                            source.searchLyrics(query).asSequence()
                                .filter {
                                    it.id.isNotBlank() && it.id.length <= 1024 && it.title.isNotBlank() &&
                                        it.title.length <= 512 && it.artist.length <= 512 && it.album.length <= 512 &&
                                        (it.syncedLyrics?.length ?: 0) <= MAX_LYRIC_BYTES && (it.plainLyrics?.length ?: 0) <= MAX_LYRIC_BYTES
                                }
                                .distinctBy { it.id }.take(50).map { LyricRanking.score(query, source, it) }.toList()
                        }.getOrNull()
                    }
                }
            }.awaitAll()
        }
        check(results.any { it != null }) { "歌词源请求失败，请稍后重试" }
        results.filterNotNull().flatten()
            .sortedWith(compareByDescending<LyricMatch> { it.score }.thenByDescending { !it.candidate.syncedLyrics.isNullOrBlank() })
            .distinctBy { it.candidate.content ?: (it.source to it.candidate.id) }.take(50)
    }

    private fun LyricEntity.result(): LyricResult {
        val document = if (instrumental) LyricDocument(instrumental = true) else LrcParser.document(raw)
        return LyricResult(requireNotNull(document) { "歌词为空、过大或格式无效" }, origin, manual, clipRelative)
    }

    private suspend fun store(entity: LyricEntity): LyricResult {
        val result = entity.result()
        currentCoroutineContext().ensureActive()
        dao.save(entity)
        return result
    }

    suspend fun import(uid: String, raw: String) = withContext(Dispatchers.IO) {
        store(LyricEntity(uid, true, "本地导入", raw, false, false, System.currentTimeMillis()))
    }

    suspend fun select(uid: String, match: LyricMatch, manual: Boolean = true) = withContext(Dispatchers.IO) {
        check(online() && providers().any { it === match.source }) { "歌词源已停用，请重新搜索" }
        val candidate = match.candidate
        val raw = if (candidate.instrumental) "" else withTimeoutOrNull(timeoutMs) {
            attempt { match.source.resolveLyrics(candidate) }.getOrNull()
        } ?: error("未能加载该版本，请尝试其他候选")
        check(online() && providers().any { it === match.source }) { "歌词源已停用，请重新搜索" }
        store(LyricEntity(uid, manual, match.source.displayName.take(128), raw, candidate.instrumental,
            match.clipRelative, System.currentTimeMillis()))
    }

    suspend fun load(track: Track, refresh: Boolean = false): LyricResult = withContext(Dispatchers.IO) {
        val since = if (refresh) Long.MAX_VALUE else System.currentTimeMillis() - 30L * 86400000
        dao.find(track.uid, since)?.let { return@withContext it.result() }
        if (track.isLive) return@withContext LyricResult(message = "直播不自动匹配歌词")
        val source = registry.getEnabledSources().firstOrNull { it.id == track.sourceId }
        val enabled = online()
        if (source != null && (enabled || source.lyricsOffline)) {
            val embedded = withTimeoutOrNull(timeoutMs) { attempt { source.getLyric(track) }.getOrNull() }
            if (!embedded.isNullOrBlank()) {
                val entry = LyricEntity(track.uid, false, "音源自带", embedded, false, false, System.currentTimeMillis())
                attempt { store(entry) }.getOrNull()?.let { return@withContext it }
            }
        }
        if (!enabled) return@withContext LyricResult(message = "在线歌词已关闭，可导入本地文件")
        val query = TrackMetadataParser.parse(track)
        val matches = search(query)
        val best = LyricRanking.automatic(matches)
        if (best != null) {
            attempt { select(track.uid, best, manual = false) }.getOrNull()?.let { return@withContext it }
        }
        LyricResult(choices = matches, message = when {
            matches.isEmpty() -> "暂无匹配歌词"
            best == null -> "找到候选歌词，请手动选择"
            else -> "该版本加载失败，请手动选择"
        })
    }
}
