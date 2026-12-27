package com.teatime.music.source.engine

import android.util.Base64
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.define
import com.dokar.quickjs.binding.function
import com.dokar.quickjs.quickJs
import com.teatime.music.attempt
import com.teatime.music.data.network.HttpClientProvider
import com.teatime.music.domain.model.AudioStream
import com.teatime.music.domain.model.Playlist
import com.teatime.music.domain.model.Track
import com.teatime.music.source.MusicSource
import com.teatime.music.source.lyrics.LyricCandidate
import com.teatime.music.source.lyrics.LyricQuery
import com.teatime.music.source.lyrics.LyricSource
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup

@Serializable
data class JsHttpResponse(
    val status: Int,
    val url: String,
    val body: String,
    val headers: Map<String, String> = emptyMap(),
)

@Serializable
data class JsHtmlNode(
    val text: String,
    val html: String,
    val href: String,
    val src: String,
)

@Serializable
data class JsPluginMeta(
    val id: String,
    val name: String,
    val version: String = "1.0.0",
    val author: String = "Community",
    val description: String = "QuickJS 外部音源插件",
    val supportsChapters: Boolean = false,
)

/**
 * QuickJS 通用脚本音源运行时（平台中立）：
 * - 每个外部 JS 插件拥有隔离的 CookieJar、用户可选自定义 Cookie/Headers 与单实例 QuickJs 上下文；
 * - 主程序仅向沙箱暴露通用的基础能力：httpGet / httpPost / md5 / sha256 / base64 / parseHtml / cookies；
 * - 插件导出标准 globalThis.teatimePlugin 对象即可无缝接入搜索、歌单、分集/章节、流解析与歌词全链路。
 */
class QuickJsMusicSource(
    val rule: SourceRule,
    baseHttpClient: OkHttpClient = HttpClientProvider.client,
    grant: () -> CookieGrant? = { null },
) : MusicSource {

    override val id: String = rule.id
    override val displayName: String = rule.name
    override val description: String = "${rule.description} · JS v${rule.version}"
    override val supportsChapters: Boolean = rule.supportsChapters
    override val supportsAudio = rule.supportsAudio
    override val lyricSource: LyricSource? = if (!rule.supportsLyrics) null else object : LyricSource {
        override val displayName = rule.name

        override suspend fun searchLyrics(query: LyricQuery): List<LyricCandidate> {
            val raw = invokePluginMethod("searchLyrics", HttpClientProvider.json.encodeToString(listOf(query)))
            if (raw == "null") return emptyList()
            val rows = HttpClientProvider.json.parseToJsonElement(raw) as? JsonArray ?: error("歌词候选格式错误")
            return rows.take(50).mapNotNull {
                runCatching { HttpClientProvider.json.decodeFromJsonElement(LyricCandidate.serializer(), it) }.getOrNull()
            }
        }

        override suspend fun resolveLyrics(candidate: LyricCandidate): String? {
            candidate.content?.let { return it }
            val raw = invokePluginMethod("resolveLyrics", HttpClientProvider.json.encodeToString(listOf(candidate)))
            if (raw == "__TEATIME_UNSUPPORTED__" || raw == "null") return null
            return HttpClientProvider.json.decodeFromString<String>(raw)
        }
    }

    // 每个插件独立的内存 CookieJar 与轻量 KV 缓存（跨沙箱调用保持状态，同时调用结束即释放 JS 内存）
    private val cookies = PluginCookies(grant)
    private val memoryCache = ConcurrentHashMap<String, String>()
    private val pluginClient = baseHttpClient.newBuilder()
        .callTimeout(15, TimeUnit.SECONDS)
        .cookieJar(cookies)
        .build()
    private val evalMutex = Mutex()

    override fun authorizedHeaders(url: String) = cookies.authorizedHeaders(url)

    fun clearSession() {
        cookies.clear()
        memoryCache.clear()
    }

    /**
     * 在受控 QuickJS 沙箱中执行插件方法并返回 JSON 字符串结果。
     */
    private suspend fun invokePluginMethod(methodName: String, argsJson: String): String =
        evalMutex.withLock {
            withContext(Dispatchers.IO) {
                quickJs {
                    memoryLimit = 32L * 1024 * 1024
                    bindHostBridge()
                    // 初始化 module/exports 兼容层并加载插件源码
                    evaluate<Any?>(
                        """
                        globalThis.module = { exports: {} };
                        globalThis.exports = globalThis.module.exports;
                        """.trimIndent()
                    )
                    evaluate<Any?>(rule.script)
                    evaluate<Any?>(
                        """
                        if (!globalThis.teatimePlugin && globalThis.module && globalThis.module.exports && globalThis.module.exports.id) {
                            globalThis.teatimePlugin = globalThis.module.exports;
                        }
                        """.trimIndent()
                    )

                    val callScript = """
                        (async function() {
                            const plugin = globalThis.teatimePlugin;
                            if (!plugin) {
                                throw new Error("插件未导出 globalThis.teatimePlugin 或 module.exports");
                            }
                            const fn = plugin[${HttpClientProvider.json.encodeToString(methodName)}];
                            if (typeof fn !== "function") {
                                return "__TEATIME_UNSUPPORTED__";
                            }
                            const args = JSON.parse(${HttpClientProvider.json.encodeToString(argsJson)});
                            const res = await fn.apply(plugin, args);
                            return res === undefined || res === null ? "null" : JSON.stringify(res);
                        })().then(
                            value => { globalThis.__teatimeResult = value; },
                            error => { globalThis.__teatimeError = String(error); }
                        );
                        void 0;
                    """.trimIndent()

                    // quickjs-kt drains pending jobs but does not unwrap the returned JS Promise.
                    evaluate<Any?>(callScript)
                    evaluate<String>("""
                        if (globalThis.__teatimeError !== undefined) throw new Error(globalThis.__teatimeError);
                        if (typeof globalThis.__teatimeResult !== 'string') throw new Error("插件未返回结果");
                        globalThis.__teatimeResult;
                    """.trimIndent())
                }
            }
        }

    private fun QuickJs.bindHostBridge() {
        val requests = AtomicInteger()
        define("teatime") {
            asyncFunction("httpGet") { args ->
                val url = args.getOrNull(0)?.toString().orEmpty()
                val headersRaw = args.getOrNull(1)?.toString()
                check(requests.incrementAndGet() <= 24) { "插件请求次数超限" }
                performHttp("GET", url, null, headersRaw)
            }

            asyncFunction("httpPost") { args ->
                val url = args.getOrNull(0)?.toString().orEmpty()
                val body = args.getOrNull(1)?.toString().orEmpty()
                val headersRaw = args.getOrNull(2)?.toString()
                check(requests.incrementAndGet() <= 24) { "插件请求次数超限" }
                performHttp("POST", url, body, headersRaw)
            }

            function("md5") { args ->
                val text = args.getOrNull(0)?.toString().orEmpty()
                hashHex("MD5", text)
            }

            function("sha256") { args ->
                val text = args.getOrNull(0)?.toString().orEmpty()
                hashHex("SHA-256", text)
            }

            function("base64Encode") { args ->
                val text = args.getOrNull(0)?.toString().orEmpty()
                Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            }

            function("base64Decode") { args ->
                val encoded = args.getOrNull(0)?.toString().orEmpty()
                String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8)
            }

            function("setCookie") { args ->
                val domain = args.getOrNull(0)?.toString().orEmpty()
                val name = args.getOrNull(1)?.toString().orEmpty()
                val value = args.getOrNull(2)?.toString().orEmpty()
                cookies.put(domain, name, value)
                "ok"
            }

            function("clearCookies") { _ ->
                cookies.clear()
                "ok"
            }

            function("getCache") { args ->
                val key = args.getOrNull(0)?.toString().orEmpty()
                memoryCache[key] ?: ""
            }

            function("setCache") { args ->
                val key = args.getOrNull(0)?.toString().orEmpty()
                val value = args.getOrNull(1)?.toString().orEmpty()
                if (key.isNotEmpty()) {
                    require(key.length <= 256 && value.length <= 16384) { "插件缓存条目过大" }
                    if (value.isEmpty()) memoryCache.remove(key) else {
                        check(memoryCache.size < 128 || memoryCache.containsKey(key)) { "插件缓存已满" }
                        memoryCache[key] = value
                    }
                }
                "ok"
            }

            function("getUserHeaders") { _ ->
                "{}" // User credentials are never exposed to JavaScript.
            }

            function("parseHtml") { args ->
                val html = args.getOrNull(0)?.toString().orEmpty()
                val baseUrl = args.getOrNull(1)?.toString().orEmpty()
                val selector = args.getOrNull(2)?.toString().orEmpty()
                val doc = Jsoup.parse(html, baseUrl)
                val nodes = doc.select(selector).map { el ->
                    JsHtmlNode(
                        text = el.text(),
                        html = el.html(),
                        href = el.absUrl("href").ifBlank { el.attr("href") },
                        src = el.absUrl("src").ifBlank { el.attr("src") },
                    )
                }
                HttpClientProvider.json.encodeToString(nodes)
            }
        }
    }

    private suspend fun performHttp(
        method: String,
        url: String,
        body: String?,
        headersJson: String?,
    ): String = withContext(Dispatchers.IO) {
        val parsedHeaders = if (!headersJson.isNullOrBlank()) {
            runCatching {
                HttpClientProvider.json.decodeFromString<Map<String, String>>(headersJson)
            }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }

        val reqBuilder = Request.Builder().url(url)
        parsedHeaders.forEach { (k, v) ->
            if (v.isNotBlank()) reqBuilder.header(k, v)
        }
        if (parsedHeaders.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            reqBuilder.header("User-Agent", SourceRule.DEFAULT_UA)
        }

        if (method == "POST") {
            val contentType = parsedHeaders.entries
                .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                ?.value
                ?: "application/json; charset=utf-8"
            reqBuilder.post((body ?: "").toRequestBody(contentType.toMediaTypeOrNull()))
        } else {
            reqBuilder.get()
        }

        pluginClient.newCall(reqBuilder.build()).execute().use { resp ->
            val respHeaders = buildMap {
                resp.headers.names().forEach { name ->
                    resp.header(name)?.let { put(name.lowercase(), it) }
                }
            }
            val payload = JsHttpResponse(
                status = resp.code,
                url = resp.request.url.toString(),
                body = resp.body?.limitedText().orEmpty(),
                headers = respHeaders,
            )
            HttpClientProvider.json.encodeToString(payload)
        }
    }

    private fun hashHex(algorithm: String, input: String): String {
        val digest = MessageDigest.getInstance(algorithm).digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    override suspend fun searchTracks(query: String, page: Int): List<Track> {
        val args = HttpClientProvider.json.encodeToString(listOf(query, page.toString()))
        val raw = invokePluginMethod("searchTracks", args)
        if (raw == "__TEATIME_UNSUPPORTED__" || raw == "null") return emptyList()
        return parseTrackList(raw, 100)
    }

    override suspend fun searchPlaylists(query: String, page: Int): List<Playlist> {
        val args = HttpClientProvider.json.encodeToString(listOf(query, page.toString()))
        val raw = invokePluginMethod("searchPlaylists", args)
        if (raw == "__TEATIME_UNSUPPORTED__" || raw == "null") return emptyList()
        val arr = HttpClientProvider.json.parseToJsonElement(raw) as? JsonArray ?: return emptyList()
        return arr.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val pid = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (pid.isBlank() || name.isBlank()) return@mapNotNull null
            Playlist(
                id = pid,
                name = name,
                description = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                coverUrl = obj["coverUrl"]?.jsonPrimitive?.contentOrNull,
                sourceId = id,
                trackCount = obj["trackCount"]?.jsonPrimitive?.intOrNull ?: 0,
                isLocal = false,
            )
        }
    }

    override suspend fun getPlaylistTracks(playlistId: String): List<Track> {
        val args = HttpClientProvider.json.encodeToString(listOf(playlistId))
        val raw = invokePluginMethod("getPlaylistTracks", args)
        if (raw == "__TEATIME_UNSUPPORTED__" || raw == "null") return emptyList()
        return parseTrackList(raw)
    }

    private fun trackArguments(track: Track): String = HttpClientProvider.json.encodeToString(
        listOf(track.copy(localFilePath = null, fileSizeBytes = 0))
    )

    override suspend fun getTrackChapters(track: Track): List<Track> {
        if (!supportsChapters) return emptyList()
        val args = trackArguments(track)
        val raw = invokePluginMethod("getTrackChapters", args)
        if (raw == "__TEATIME_UNSUPPORTED__" || raw == "null") return emptyList()
        return parseTrackList(raw)
    }

    override suspend fun resolveStream(track: Track): AudioStream {
        val args = trackArguments(track)
        val raw = invokePluginMethod("resolveStream", args)
        if (raw == "__TEATIME_UNSUPPORTED__" || raw == "null") {
            error("插件 [$displayName] 未实现 resolveStream")
        }
        val obj = HttpClientProvider.json.parseToJsonElement(raw).jsonObject
        val url = obj["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: error("插件 [$displayName] 未返回有效音频流 URL")
        val headersObj = obj["headers"] as? JsonObject
        val headers = buildMap {
            headersObj?.forEach { (k, v) ->
                v.jsonPrimitive.contentOrNull?.let { put(k, it) }
            }
        }
        return AudioStream(
            url = url.toHttpUrl().toString(),
            headers = headers,
            mimeType = obj["mimeType"]?.jsonPrimitive?.contentOrNull,
            bitrateKbps = obj["bitrateKbps"]?.jsonPrimitive?.intOrNull,
            expiresAtMs = obj["expiresAtMs"]?.jsonPrimitive?.longOrNull,
        )
    }

    override suspend fun getLyric(track: Track): String? {
        val args = trackArguments(track)
        val raw = attempt { invokePluginMethod("getLyric", args) }.getOrNull() ?: return null
        if (raw == "__TEATIME_UNSUPPORTED__" || raw == "null") return null
        return runCatching { HttpClientProvider.json.decodeFromString<String>(raw) }.getOrNull()
    }

    private fun parseTrackList(rawJson: String, limit: Int = 5000): List<Track> {
        val arr = HttpClientProvider.json.parseToJsonElement(rawJson) as? JsonArray ?: return emptyList()
        return arr.take(limit).mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val trackId = obj["trackId"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (trackId.isBlank() || title.isBlank()) return@mapNotNull null
            val extrasObj = obj["extras"] as? JsonObject
            val extras = buildMap {
                extrasObj?.forEach { (k, v) ->
                    v.jsonPrimitive.contentOrNull?.let { put(k, it) }
                }
            }
            Track(
                sourceId = id,
                trackId = trackId,
                title = title,
                artist = obj["artist"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { displayName },
                album = obj["album"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                coverUrl = obj["coverUrl"]?.jsonPrimitive?.contentOrNull,
                durationMs = obj["durationMs"]?.jsonPrimitive?.longOrNull ?: 0L,
                extras = extras,
            )
        }
    }

    companion object {
        /**
         * 静态加载一段 JS 脚本，读取其导出的插件元信息并转换为标准 SourceRule（type = "js"）。
         */
        suspend fun inspectScriptToRule(script: String): SourceRule = withContext(Dispatchers.IO) {
            require(script.length <= 1024 * 1024) { "插件脚本过大" }
            val metaJson = quickJs {
                memoryLimit = 16L * 1024 * 1024
                evaluate<Any?>(
                    """
                    globalThis.module = { exports: {} };
                    globalThis.exports = globalThis.module.exports;
                    """.trimIndent()
                )
                evaluate<Any?>(script)
                evaluate<String>(
                    """
                    (function() {
                        const p = globalThis.teatimePlugin || (globalThis.module && globalThis.module.exports);
                        if (!p || !p.id || !p.name) {
                            throw new Error("JS 插件必须导出包含 id 与 name 的 globalThis.teatimePlugin 对象");
                        }
                        return JSON.stringify({
                            id: String(p.id),
                            name: String(p.name),
                            version: p.version ? String(p.version) : "1.0.0",
                            author: p.author ? String(p.author) : "Community",
                            description: p.description ? String(p.description) : "QuickJS 外部音源插件",
                            supportsChapters: Boolean(p.supportsChapters),
                            supportsAudio: !p.capabilities || p.capabilities.audio !== false,
                            supportsLyrics: !!(p.capabilities && p.capabilities.lyrics === true && typeof p.searchLyrics === "function")
                        });
                    })();
                    """.trimIndent()
                )
            }
            val obj = HttpClientProvider.json.parseToJsonElement(metaJson).jsonObject
            SourceRule(
                id = obj["id"]!!.jsonPrimitive.content,
                name = obj["name"]!!.jsonPrimitive.content,
                type = "js",
                version = obj["version"]?.jsonPrimitive?.contentOrNull ?: "1.0.0",
                author = obj["author"]?.jsonPrimitive?.contentOrNull ?: "Community",
                description = obj["description"]?.jsonPrimitive?.contentOrNull ?: "QuickJS 外部音源插件",
                supportsChapters = obj["supportsChapters"]?.jsonPrimitive?.booleanOrNull ?: false,
                supportsAudio = obj["supportsAudio"]!!.jsonPrimitive.booleanOrNull ?: true,
                supportsLyrics = obj["supportsLyrics"]!!.jsonPrimitive.booleanOrNull ?: false,
                script = script,
            )
        }
    }
}
