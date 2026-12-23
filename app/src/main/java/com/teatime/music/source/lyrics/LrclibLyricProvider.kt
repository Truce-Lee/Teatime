package com.teatime.music.source.lyrics

import com.teatime.music.data.network.HttpClientProvider
import com.teatime.music.domain.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
private data class LrcLibResponse(
    val syncedLyrics: String? = null,
    val plainLyrics: String? = null,
)

/**
 * 公共开放歌词匹配服务（LRCLIB）：
 * 当音源本身（如本地音乐、网页规则源、视频流源）未自带歌词时，
 * 自动清理标题噪声并尝试拉取标准 LRC 同步歌词。
 */
class LrclibLyricProvider(
    private val okHttpClient: OkHttpClient = HttpClientProvider.client,
) {
    private val noiseBracketRegex = Regex("""[【\[(\（].*?[】\])\）]""")

    suspend fun fetchLyrics(track: Track): String? = withContext(Dispatchers.IO) {
        val cleanedTitle = cleanTitle(track.title)
        val cleanedArtist = track.artist.takeUnless { it.contains("未知") }.orEmpty().trim()
        if (cleanedTitle.isBlank()) return@withContext null

        // 1. 优先精确匹配 /api/get
        val exact = queryExact(cleanedTitle, cleanedArtist, track.durationMs)
        if (!exact.isNullOrBlank()) return@withContext exact

        // 2. 兜底搜索 /api/search
        querySearch(cleanedTitle, cleanedArtist)
    }

    private fun queryExact(title: String, artist: String, durationMs: Long): String? = runCatching {
        val urlBuilder = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", title)
        if (artist.isNotBlank()) {
            urlBuilder.addQueryParameter("artist_name", artist)
        }
        if (durationMs > 0L) {
            urlBuilder.addQueryParameter("duration", (durationMs / 1000L).toString())
        }
        val request = Request.Builder()
            .url(urlBuilder.build())
            .header("User-Agent", "TeatimeMusic/0.1 (Android)")
            .build()
        okHttpClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            val body = resp.body?.string().orEmpty()
            val parsed = HttpClientProvider.json.decodeFromString<LrcLibResponse>(body)
            parsed.syncedLyrics?.takeIf { it.isNotBlank() }
        }
    }.getOrNull()

    private fun querySearch(title: String, artist: String): String? = runCatching {
        val q = if (artist.isNotBlank()) "$title $artist" else title
        val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", q)
            .build()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "TeatimeMusic/0.1 (Android)")
            .build()
        okHttpClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            val body = resp.body?.string().orEmpty()
            val list = HttpClientProvider.json.decodeFromString<List<LrcLibResponse>>(body)
            list.firstOrNull { !it.syncedLyrics.isNullOrBlank() }?.syncedLyrics
        }
    }.getOrNull()

    private fun cleanTitle(raw: String): String {
        val stripped = noiseBracketRegex.replace(raw, " ").trim()
        return stripped.ifBlank { raw.trim() }
    }
}
