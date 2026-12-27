package com.teatime.music.source.engine

import com.teatime.music.domain.model.AudioStream
import com.teatime.music.domain.model.Playlist
import com.teatime.music.domain.model.Track
import com.teatime.music.source.MusicSource
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.parser.Parser

/**
 * 声明式外部音源规则与脚本插件载体（类 Kazumi 壳与源分离架构）
 *
 * 支持三种模式：
 * - type = "js"  ：QuickJS 沙箱脚本插件（功能最完整，支持异步 HTTP、加签、分页、多章节/合集与歌词）
 * - type = "html"：通过 CSS 选择器（Jsoup）解析公开网页中的歌曲列表与音频直链
 * - type = "rss" ：解析标准播客 / 音乐电台 RSS 2.0 XML（自动读取 <enclosure> 音频直链）
 */
@Serializable
data class SourceRule(
    val id: String,
    val name: String,
    val type: String = "html", // "js" | "html" | "rss"
    val version: String = "1.0.0",
    val author: String = "Community",
    val description: String = "自定义规则源",
    val supportsChapters: Boolean = false,
    val script: String = "", // type = "js" 时保存完整 JS 插件源码
    val baseUrl: String = "",
    val searchUrlTemplate: String = "", // html 模式用 @keyword / @page；rss 模式填 RSS Feed URL
    val listSelector: String = "",
    val titleSelector: String = "",
    val artistSelector: String = "",
    val linkSelector: String = "",
    val coverSelector: String = "",
    val audioUrlSelector: String = "audio source[src], audio[src]",
    val referer: String = "",
    val userAgent: String = DEFAULT_UA,
    val supportsAudio: Boolean = true,
    val supportsLyrics: Boolean = false,
) {
    companion object {
        const val DEFAULT_UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
    }

    fun toMusicSource(
        okHttpClient: OkHttpClient,
        grant: () -> CookieGrant? = { null },
    ): MusicSource = if (type.equals("js", ignoreCase = true)) {
        QuickJsMusicSource(
            rule = this,
            baseHttpClient = okHttpClient,
            grant = grant,
        )
    } else {
        RuleBasedMusicSource(
            rule = this,
            okHttpClient = okHttpClient,
            grant = grant,
        )
    }
}

class RuleBasedMusicSource(
    val rule: SourceRule,
    okHttpClient: OkHttpClient,
    grant: () -> CookieGrant? = { null },
) : MusicSource {

    private val cookies = PluginCookies(grant)
    private val client = okHttpClient.newBuilder().cookieJar(cookies).build()
    fun clearSession() = cookies.clear()

    override val id: String = rule.id
    override val displayName: String = rule.name
    override val description: String =
        "${rule.description} · ${rule.type.uppercase()} v${rule.version}"

    override suspend fun searchTracks(query: String, page: Int): List<Track> =
        if (rule.type.equals("rss", ignoreCase = true)) {
            searchRssTracks(query, page)
        } else {
            searchHtmlTracks(query, page)
        }

    override suspend fun searchPlaylists(query: String, page: Int): List<Playlist> {
        if (!rule.type.equals("rss", ignoreCase = true) || page > 1) return emptyList()
        return listOf(
            Playlist(
                id = "rss_feed",
                name = rule.name,
                description = rule.description,
                sourceId = id,
                isLocal = false,
            )
        )
    }

    override suspend fun getPlaylistTracks(playlistId: String): List<Track> =
        if (rule.type.equals("rss", ignoreCase = true)) {
            searchRssTracks(query = "", page = 1)
        } else {
            emptyList()
        }

    private suspend fun searchRssTracks(query: String, page: Int): List<Track> = withContext(Dispatchers.IO) {
        if (page > 1) return@withContext emptyList()
        val feedUrl = rule.searchUrlTemplate.ifBlank { rule.baseUrl }
        if (feedUrl.isBlank()) return@withContext emptyList()

        val xml = fetchText(feedUrl)
        val doc = Jsoup.parse(xml, feedUrl, Parser.xmlParser())
        val channelTitle = doc.selectFirst("channel > title")?.text()?.trim().orEmpty().ifBlank { rule.name }
        val channelCover = doc.selectFirst("channel > image > url")?.text()?.trim()
            ?: doc.selectFirst("channel > itunes|image")?.attr("href")

        val allItems = doc.select("item").mapNotNull { item ->
            val enclosureUrl = item.selectFirst("enclosure")?.attr("url")?.trim().orEmpty()
            if (enclosureUrl.isBlank()) return@mapNotNull null
            val title = item.selectFirst("title")?.text()?.trim().orEmpty().ifBlank { "未命名节目" }
            val author = item.selectFirst("itunes|author, author")?.text()?.trim().orEmpty()
                .ifBlank { channelTitle }
            val cover = item.selectFirst("itunes|image")?.attr("href")?.ifBlank { null } ?: channelCover
            val durationMs = parseRssDuration(item.selectFirst("itunes|duration")?.text())

            Track(
                sourceId = id,
                trackId = enclosureUrl,
                title = title,
                artist = author,
                album = channelTitle,
                coverUrl = cover,
                durationMs = durationMs,
                extras = mapOf("audioUrl" to enclosureUrl),
            )
        }

        val q = query.trim().lowercase()
        if (q.isEmpty()) allItems else allItems.filter {
            it.title.lowercase().contains(q) || it.artist.lowercase().contains(q)
        }
    }

    private suspend fun searchHtmlTracks(query: String, page: Int): List<Track> = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(query, Charsets.UTF_8.name())
        val url = rule.searchUrlTemplate
            .replace("@keyword", encoded)
            .replace("@page", page.toString())

        val html = fetchText(url)
        val doc = Jsoup.parse(html, rule.baseUrl)
        doc.select(rule.listSelector).mapNotNull { item ->
            val title = item.selectFirst(rule.titleSelector)?.text()?.trim().orEmpty()
            val href = item.selectFirst(rule.linkSelector)?.absUrl("href")
                ?.ifBlank { item.selectFirst(rule.linkSelector)?.attr("href") }
                .orEmpty()
            if (title.isBlank() || href.isBlank()) return@mapNotNull null

            val artist = if (rule.artistSelector.isNotBlank()) {
                item.selectFirst(rule.artistSelector)?.text()?.trim().orEmpty()
            } else {
                rule.name
            }
            val cover = if (rule.coverSelector.isNotBlank()) {
                item.selectFirst(rule.coverSelector)?.absUrl("src")
                    ?.ifBlank { item.selectFirst(rule.coverSelector)?.attr("data-src") }
            } else {
                null
            }

            Track(
                sourceId = id,
                trackId = href,
                title = title,
                artist = artist.ifBlank { "未知艺术家" },
                coverUrl = cover,
                extras = mapOf("pageUrl" to href),
            )
        }
    }

    override suspend fun resolveStream(track: Track): AudioStream = withContext(Dispatchers.IO) {
        val directAudio = track.extras["audioUrl"]
        if (!directAudio.isNullOrBlank()) {
            return@withContext stream(directAudio)
        }

        val targetUrl = track.extras["pageUrl"] ?: track.trackId
        if (targetUrl.endsWith(".mp3", true) ||
            targetUrl.endsWith(".flac", true) ||
            targetUrl.endsWith(".m4a", true) ||
            targetUrl.endsWith(".ogg", true) ||
            targetUrl.endsWith(".m3u8", true)
        ) {
            return@withContext stream(targetUrl)
        }

        val html = fetchText(targetUrl)
        val doc = Jsoup.parse(html, targetUrl)
        val audioUrl = doc.selectFirst(rule.audioUrlSelector)?.absUrl("src")
            ?.ifBlank { doc.selectFirst(rule.audioUrlSelector)?.attr("src") }
            ?: error("规则 [${rule.name}] 未能在页面中解析到音频地址")

        stream(audioUrl)
    }

    override fun authorizedHeaders(url: String) = cookies.authorizedHeaders(url)

    private fun stream(url: String) = AudioStream(url.toHttpUrl().toString(), defaultHeaders())

    private fun fetchText(url: String): String {
        val request = Request.Builder()
            .url(url)
            .apply {
                defaultHeaders().forEach { (k, v) -> header(k, v) }
            }
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}: $url")
            return response.body?.limitedText().orEmpty()
        }
    }

    private fun defaultHeaders(): Map<String, String> = buildMap {
        put("User-Agent", rule.userAgent)
        if (rule.referer.isNotBlank()) {
            put("Referer", rule.referer)
        } else if (rule.baseUrl.isNotBlank()) {
            put("Referer", rule.baseUrl)
        }
    }

    private fun parseRssDuration(raw: String?): Long {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return 0L
        text.toLongOrNull()?.let { return it * 1000L }
        val parts = text.split(":").mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> (parts[0] * 60 + parts[1]) * 1000L
            3 -> (parts[0] * 3600 + parts[1] * 60 + parts[2]) * 1000L
            else -> 0L
        }
    }
}
