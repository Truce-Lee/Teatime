package com.teatime.music.source.impl

import com.teatime.music.data.network.HttpClientProvider
import com.teatime.music.domain.model.AudioStream
import com.teatime.music.domain.model.Track
import com.teatime.music.source.MusicSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Radio Browser 开源全球网络音乐电台（社区维护，免费公开 API，无需 Key）：
 * 可搜索全球 Anime / J-Pop / Lo-Fi / Jazz / Classical / 华语等 24 小时免费在线音乐电台。
 */
class RadioBrowserSource(
    private val okHttpClient: OkHttpClient = HttpClientProvider.client,
) : MusicSource {

    companion object {
        const val SOURCE_ID = "radio_browser"
        private val MIRRORS = listOf(
            "https://de1.api.radio-browser.info",
            "https://at1.api.radio-browser.info",
            "https://fi1.api.radio-browser.info",
        )
    }

    override val id: String = SOURCE_ID
    override val displayName: String = "全球音乐电台"
    override val description: String = "Radio Browser 开源电台库（搜 anime / lofi / jazz / jpop 听直播）"

    override suspend fun searchTracks(query: String, page: Int): List<Track> = withContext(Dispatchers.IO) {
        if (page > 1) return@withContext emptyList()
        val trimmed = query.trim()

        var lastError: Throwable? = null
        for (mirror in MIRRORS) {
            val res = runCatching {
                val urlBuilder = "$mirror/json/stations/search".toHttpUrl().newBuilder()
                    .addQueryParameter("hidebroken", "true")
                    .addQueryParameter("order", "clickcount")
                    .addQueryParameter("reverse", "true")
                    .addQueryParameter("limit", "20")
                if (trimmed.isNotEmpty()) {
                    urlBuilder.addQueryParameter("name", trimmed)
                } else {
                    urlBuilder.addQueryParameter("tag", "anime")
                }

                val req = Request.Builder()
                    .url(urlBuilder.build())
                    .header("User-Agent", "TeatimeMusic/0.1 (Android)")
                    .header("Accept", "application/json")
                    .build()

                okHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("RadioBrowser HTTP ${resp.code}")
                    val text = resp.body?.string().orEmpty()
                    HttpClientProvider.json.parseToJsonElement(text) as? JsonArray
                        ?: emptyList()
                }
            }
            if (res.isSuccess) {
                val array = res.getOrThrow()
                return@withContext array.mapNotNull { elem ->
                    val obj = elem as? JsonObject ?: return@mapNotNull null
                    val uuid = obj["stationuuid"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    val streamUrl = obj["url_resolved"]?.jsonPrimitive?.contentOrNull?.trim()
                        ?.ifBlank { obj["url"]?.jsonPrimitive?.contentOrNull?.trim() }
                        .orEmpty()
                    if (uuid.isBlank() || name.isBlank() || streamUrl.isBlank()) return@mapNotNull null

                    val country = obj["country"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val codec = obj["codec"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val bitrate = obj["bitrate"]?.jsonPrimitive?.intOrNull ?: 0
                    val favicon = obj["favicon"]?.jsonPrimitive?.contentOrNull?.takeIf {
                        it.startsWith("http://") || it.startsWith("https://")
                    }
                    val subtitle = buildList {
                        if (country.isNotBlank()) add(country)
                        if (codec.isNotBlank()) add(codec)
                        if (bitrate > 0) add("${bitrate}kbps")
                    }.joinToString(" · ").ifBlank { "Live Radio" }

                    Track(
                        sourceId = SOURCE_ID,
                        trackId = uuid,
                        title = name,
                        artist = subtitle,
                        album = "Live Radio",
                        coverUrl = favicon,
                        durationMs = 0L,
                        extras = mapOf(
                            "streamUrl" to streamUrl,
                            "bitrate" to bitrate.toString(),
                        ),
                    )
                }
            } else {
                lastError = res.exceptionOrNull()
            }
        }
        throw lastError ?: IllegalStateException("无法连接 Radio Browser 电台节点")
    }

    override suspend fun resolveStream(track: Track): AudioStream {
        val url = track.extras["streamUrl"] ?: error("缺少电台流地址")
        return AudioStream(
            url = url,
            headers = mapOf("User-Agent" to "TeatimeMusic/0.1 (Android)"),
            bitrateKbps = track.extras["bitrate"]?.toIntOrNull()?.takeIf { it > 0 },
        )
    }
}
