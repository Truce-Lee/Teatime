package com.teatime.music.source.impl

import com.teatime.music.data.network.HttpClientProvider
import com.teatime.music.domain.model.AudioStream
import com.teatime.music.domain.model.Playlist
import com.teatime.music.domain.model.Track
import com.teatime.music.source.MusicSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * B 站公开音频源适配器（仅用于个人学习，解析公开投稿与 DASH 纯音频流）：
 * - 自动拉取 /x/frontend/finger/spi 指纹（buvid3 / buvid4）+ WBI 签名，显著降低搜索 412/-352 偶发失败
 * - 搜索支持多级容错（wbi/search/type -> 刷新会话重试 -> wbi/search/all/v2 -> search/type 兜底）
 * - 支持直接粘贴 BV 号、完整视频链接或 b23.tv 短链，自动展开多分 P（pages）与视频合集（ugc_season）
 * - 播放时实时请求 DASH 纯音频流（.m4s），自动注入 Referer 防盗链头
 */
class BiliPublicSource : MusicSource {

    companion object {
        const val SOURCE_ID = "bili_public"
        private const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val REFERER_HOME = "https://www.bilibili.com/"
        private const val REFERER_SEARCH = "https://search.bilibili.com/"

        // B 站 Web 端 WBI 公开混淆索引表
        private val MIXIN_KEY_ENC_TAB = intArrayOf(
            46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
            27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
            37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4,
            22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52,
        )

        private val HTML_TAG_REGEX = Regex("<[^>]+>")
        private val BV_REGEX = Regex("""(BV[0-9A-Za-z]{10})""", RegexOption.IGNORE_CASE)
        private val SHORT_LINK_REGEX = Regex("""https?://b23\.tv/[0-9A-Za-z]+""", RegexOption.IGNORE_CASE)
    }

    override val id: String = SOURCE_ID
    override val displayName: String = "Bilibili 公开音频"
    override val description: String = "支持搜歌/UP主、BV号或 b23.tv 短链，支持多分 P / 合集展开与 DASH 纯音频"

    private val cookieStore = ConcurrentHashMap<String, MutableList<Cookie>>()
    private val biliClient: OkHttpClient = HttpClientProvider.client.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .cookieJar(object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                val hostCookies = cookieStore.getOrPut("bilibili.com") { mutableListOf() }
                synchronized(hostCookies) {
                    cookies.forEach { incoming ->
                        hostCookies.removeAll { it.name == incoming.name }
                        hostCookies.add(incoming)
                    }
                }
            }

            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                if (!url.host.endsWith("bilibili.com")) return emptyList()
                val list = cookieStore["bilibili.com"] ?: return emptyList()
                return synchronized(list) { list.toList() }
            }
        })
        .build()

    private val initMutex = Mutex()
    @Volatile
    private var wbiMixinKey: String? = null
    @Volatile
    private var wbiFetchedAt: Long = 0L
    @Volatile
    private var customCookieHeader: String = ""

    /** 可选设置用户本地 Cookie（仅存手机本地，可大幅降低匿名风控 412/-352 并解锁更高音质） */
    fun setCustomCookie(rawCookie: String) {
        customCookieHeader = rawCookie.trim()
        // 同步刷新 WBI 密钥缓存，使新会话立即生效
        wbiMixinKey = null
        wbiFetchedAt = 0L
        if (customCookieHeader.isNotEmpty()) {
            customCookieHeader.split(';').forEach { pair ->
                val idx = pair.indexOf('=')
                if (idx > 0) {
                    val name = pair.substring(0, idx).trim()
                    val value = pair.substring(idx + 1).trim()
                    if (name.isNotEmpty() && value.isNotEmpty()) {
                        putManualCookie(name, value)
                    }
                }
            }
        } else {
            cookieStore.clear()
        }
    }

    private fun putManualCookie(name: String, value: String) {
        if (value.isBlank()) return
        val list = cookieStore.getOrPut("bilibili.com") { mutableListOf() }
        val cookie = Cookie.Builder()
            .domain("bilibili.com")
            .path("/")
            .name(name)
            .value(value)
            .build()
        synchronized(list) {
            list.removeAll { it.name == name }
            list.add(cookie)
        }
    }

    private suspend fun ensureSessionAndWbi(forceRefresh: Boolean = false): String = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cached = wbiMixinKey
        if (!forceRefresh && cached != null && now - wbiFetchedAt < TimeUnit.HOURS.toMillis(4)) {
            return@withContext cached
        }
        initMutex.withLock {
            val recheck = wbiMixinKey
            if (!forceRefresh && recheck != null && System.currentTimeMillis() - wbiFetchedAt < TimeUnit.HOURS.toMillis(4)) {
                return@withLock recheck
            }

            // 1. 通过公开 SPI 接口获取有效 buvid3 / buvid4（大幅减少搜索接口 412 / -352）
            runCatching {
                val spiJson = getJson("https://api.bilibili.com/x/frontend/finger/spi", REFERER_HOME)
                val data = spiJson["data"]?.jsonObject
                data?.get("b_3")?.jsonPrimitive?.contentOrNull?.let { putManualCookie("buvid3", it) }
                data?.get("b_4")?.jsonPrimitive?.contentOrNull?.let { putManualCookie("buvid4", it) }
            }

            // 2. 访问主页补充 b_nut 等匿名基础 Cookie
            runCatching {
                val homeReq = Request.Builder()
                    .url(REFERER_HOME)
                    .header("User-Agent", BROWSER_UA)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                    .build()
                biliClient.newCall(homeReq).execute().close()
            }

            // 3. 拉取 /x/web-interface/nav 提取 WBI img_key & sub_key
            val navJson = getJson("https://api.bilibili.com/x/web-interface/nav", REFERER_HOME)
            val wbiImg = navJson["data"]?.jsonObject?.get("wbi_img")?.jsonObject
            val imgUrl = wbiImg?.get("img_url")?.jsonPrimitive?.contentOrNull.orEmpty()
            val subUrl = wbiImg?.get("sub_url")?.jsonPrimitive?.contentOrNull.orEmpty()
            val imgKey = imgUrl.substringAfterLast('/').substringBefore('.')
            val subKey = subUrl.substringAfterLast('/').substringBefore('.')
            val rawKey = imgKey + subKey
            val mixin = buildString {
                for (idx in MIXIN_KEY_ENC_TAB) {
                    if (idx < rawKey.length) append(rawKey[idx])
                }
            }.take(32)
            wbiMixinKey = mixin
            wbiFetchedAt = System.currentTimeMillis()
            mixin
        }
    }

    /** 若输入为 b23.tv 短链，跟随重定向提取真实 BV 号 */
    private fun resolveBvidFromInput(rawInput: String): String? {
        BV_REGEX.find(rawInput)?.let { return it.groupValues[1] }
        val shortMatch = SHORT_LINK_REGEX.find(rawInput) ?: return null
        return runCatching {
            val req = Request.Builder()
                .url(shortMatch.value)
                .header("User-Agent", BROWSER_UA)
                .build()
            biliClient.newCall(req).execute().use { resp ->
                val finalUrl = resp.request.url.toString()
                BV_REGEX.find(finalUrl)?.groupValues?.get(1)
            }
        }.getOrNull()
    }

    override suspend fun searchTracks(query: String, page: Int): List<Track> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        val effectiveQuery = trimmed.ifBlank { "Sony Music 官方MV" }

        // 1. 支持直接输入 BV 号、完整视频链接或 b23.tv 短链：展开全部分 P / 合集
        val directBvid = resolveBvidFromInput(trimmed)
        if (directBvid != null) {
            val chapters = fetchVideoChapters(directBvid, includeSeasonIfSinglePage = true)
            if (chapters.isNotEmpty()) return@withContext chapters
        }

        val params = mapOf(
            "search_type" to "video",
            "keyword" to effectiveQuery,
            "page" to page.toString(),
            "page_size" to "20",
        )

        var lastError: String? = null

        // 策略 A：WBI search/type
        var videoArray = queryVideoArrayViaWbiType(params, forceRefresh = false) { lastError = it }

        // 策略 B：失败时强制刷新 buvid3/4 + WBI 密钥重试
        if (videoArray.isNullOrEmpty()) {
            videoArray = queryVideoArrayViaWbiType(params, forceRefresh = true) { lastError = it }
        }

        // 策略 C：切换到 WBI 综合搜索 /x/web-interface/wbi/search/all/v2 提取 video 模块（独立风控通道）
        if (videoArray.isNullOrEmpty()) {
            videoArray = queryVideoArrayViaAllV2(effectiveQuery, page) { lastError = it }
        }

        // 策略 D：兜底无 WBI 公开搜索接口
        if (videoArray.isNullOrEmpty()) {
            videoArray = runCatching {
                val fallbackUrl = "https://api.bilibili.com/x/web-interface/search/type" +
                    "?search_type=video&keyword=${wbiEncode(effectiveQuery)}&page=$page&page_size=20"
                val root = getJson(fallbackUrl, REFERER_SEARCH)
                val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
                if (code == 0) {
                    root["data"]?.jsonObject?.get("result") as? JsonArray
                } else {
                    lastError = "风控/受限 code=$code"
                    null
                }
            }.onFailure { lastError = it.localizedMessage }.getOrNull()
        }

        if (videoArray == null) {
            val err = lastError
            if (!err.isNullOrBlank()) error(err)
        }
        val results = videoArray ?: return@withContext emptyList()
        results.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val bvid = obj["bvid"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (bvid.isBlank()) return@mapNotNull null
            val rawTitle = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val title = cleanHtml(rawTitle)
            val author = obj["author"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "Bilibili UP" }
            val pic = normalizeUrl(obj["pic"]?.jsonPrimitive?.contentOrNull)
            val durationMs = parseDurationText(obj["duration"]?.jsonPrimitive?.contentOrNull)

            Track(
                sourceId = SOURCE_ID,
                trackId = bvid,
                title = title,
                artist = author,
                album = "Bilibili",
                coverUrl = pic,
                durationMs = durationMs,
                extras = mapOf("bvid" to bvid),
            )
        }
    }

    private suspend fun queryVideoArrayViaWbiType(
        params: Map<String, String>,
        forceRefresh: Boolean,
        onError: (String) -> Unit = {},
    ): JsonArray? = runCatching {
        val signedUrl = buildSignedWbiUrl(
            "https://api.bilibili.com/x/web-interface/wbi/search/type",
            params,
            forceRefresh = forceRefresh,
        )
        val root = getJson(signedUrl, REFERER_SEARCH)
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code == 0) {
            root["data"]?.jsonObject?.get("result") as? JsonArray
        } else {
            val msg = root["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
            onError("接口受限 code=$code $msg".trim())
            null
        }
    }.onFailure { onError(it.localizedMessage ?: "网络请求异常") }.getOrNull()

    private suspend fun queryVideoArrayViaAllV2(
        keyword: String,
        page: Int,
        onError: (String) -> Unit = {},
    ): JsonArray? = runCatching {
        val signedUrl = buildSignedWbiUrl(
            "https://api.bilibili.com/x/web-interface/wbi/search/all/v2",
            mapOf("keyword" to keyword, "page" to page.toString()),
            forceRefresh = false,
        )
        val root = getJson(signedUrl, REFERER_SEARCH)
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code != 0) {
            onError("综合搜索受限 code=$code")
            return@runCatching null
        }
        val modules = root["data"]?.jsonObject?.get("result") as? JsonArray ?: return@runCatching null
        val videoModule = modules
            .mapNotNull { it as? JsonObject }
            .firstOrNull { it["result_type"]?.jsonPrimitive?.contentOrNull == "video" }
        videoModule?.get("data") as? JsonArray
    }.onFailure { onError(it.localizedMessage ?: "网络请求异常") }.getOrNull()

    override suspend fun searchPlaylists(query: String, page: Int): List<Playlist> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        // 若输入 BV 号/短链，也提供一个“分 P / 合集歌单”入口
        val directBvid = resolveBvidFromInput(trimmed)
        if (directBvid != null) {
            val chapters = fetchVideoChapters(directBvid, includeSeasonIfSinglePage = true)
            if (chapters.isNotEmpty()) {
                val first = chapters.first()
                return@withContext listOf(
                    Playlist(
                        id = directBvid,
                        name = first.album.ifBlank { first.title },
                        description = "${first.artist} · 共 ${chapters.size} 个分 P / 合集曲目",
                        coverUrl = first.coverUrl,
                        sourceId = SOURCE_ID,
                        trackCount = chapters.size,
                        isLocal = false,
                    )
                )
            }
        }

        val effectiveQuery = trimmed.ifBlank { "Sony Music" }
        val params = mapOf(
            "search_type" to "bili_user",
            "keyword" to effectiveQuery,
            "page" to page.toString(),
            "page_size" to "15",
        )
        var results = runCatching {
            val signedUrl = buildSignedWbiUrl("https://api.bilibili.com/x/web-interface/wbi/search/type", params)
            val root = getJson(signedUrl, REFERER_SEARCH)
            if (root["code"]?.jsonPrimitive?.intOrNull == 0) {
                root["data"]?.jsonObject?.get("result") as? JsonArray
            } else {
                null
            }
        }.getOrNull()

        if (results.isNullOrEmpty()) {
            results = runCatching {
                val signedUrl = buildSignedWbiUrl(
                    "https://api.bilibili.com/x/web-interface/wbi/search/type",
                    params,
                    forceRefresh = true,
                )
                val root = getJson(signedUrl, REFERER_SEARCH)
                root["data"]?.jsonObject?.get("result") as? JsonArray
            }.getOrNull()
        }

        (results ?: return@withContext emptyList()).mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val mid = obj["mid"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            val uname = cleanHtml(obj["uname"]?.jsonPrimitive?.contentOrNull.orEmpty())
            val usign = obj["usign"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val upic = normalizeUrl(obj["upic"]?.jsonPrimitive?.contentOrNull)
            val videos = obj["videos"]?.jsonPrimitive?.intOrNull ?: 0
            Playlist(
                id = "up:$mid",
                name = "$uname（UP主投稿）",
                description = usign.ifBlank { "公开投稿列表 · 共 $videos 个视频" },
                coverUrl = upic,
                sourceId = SOURCE_ID,
                trackCount = videos,
                isLocal = false,
            )
        }
    }

    override suspend fun getPlaylistTracks(playlistId: String): List<Track> = withContext(Dispatchers.IO) {
        when {
            playlistId.startsWith("up:") -> {
                val mid = playlistId.removePrefix("up:")
                fetchUploaderVideos(mid)
            }
            else -> {
                val bvid = resolveBvidFromInput(playlistId) ?: return@withContext emptyList()
                fetchVideoChapters(bvid, includeSeasonIfSinglePage = true)
            }
        }
    }

    override suspend fun getTrackChapters(track: Track): List<Track> = withContext(Dispatchers.IO) {
        val bvid = track.extras["bvid"] ?: track.trackId.substringBefore('#')
        if (bvid.isBlank()) return@withContext emptyList()
        fetchVideoChapters(bvid, includeSeasonIfSinglePage = true)
    }

    private suspend fun fetchUploaderVideos(mid: String): List<Track> {
        val params = mapOf(
            "mid" to mid,
            "ps" to "30",
            "pn" to "1",
            "order" to "pubdate",
        )
        var root = runCatching {
            val signedUrl = buildSignedWbiUrl("https://api.bilibili.com/x/space/wbi/arc/search", params)
            getJson(signedUrl, "https://space.bilibili.com/$mid/video")
        }.getOrNull()

        if (root == null || root["code"]?.jsonPrimitive?.intOrNull != 0) {
            root = runCatching {
                val retryUrl = buildSignedWbiUrl(
                    "https://api.bilibili.com/x/space/wbi/arc/search",
                    params,
                    forceRefresh = true,
                )
                getJson(retryUrl, "https://space.bilibili.com/$mid/video")
            }.getOrNull()
        }

        val vlist = root?.get("data")?.jsonObject
            ?.get("list")?.jsonObject
            ?.get("vlist") as? JsonArray
            ?: return emptyList()

        return vlist.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val bvid = obj["bvid"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (bvid.isBlank()) return@mapNotNull null
            Track(
                sourceId = SOURCE_ID,
                trackId = bvid,
                title = cleanHtml(obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty()),
                artist = obj["author"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "UP主 $mid" },
                album = "Bilibili 投稿",
                coverUrl = normalizeUrl(obj["pic"]?.jsonPrimitive?.contentOrNull),
                durationMs = parseDurationText(obj["length"]?.jsonPrimitive?.contentOrNull),
                extras = mapOf("bvid" to bvid),
            )
        }
    }

    /**
     * 完整展开 B 站视频的多分 P（data.pages）与视频合集（data.ugc_season）：
     * 1) 若 pages.size > 1：返回所有分 P（每 P 携带精确 bvid + cid）
     * 2) 若为单 P 但属于某个视频合集（ugc_season）：展开该合集内的全部曲目
     * 3) 普通单 P 视频：返回自身（带精确 cid）
     */
    private suspend fun fetchVideoChapters(
        bvid: String,
        includeSeasonIfSinglePage: Boolean,
    ): List<Track> {
        ensureSessionAndWbi(forceRefresh = false)
        val root = getJson(
            "https://api.bilibili.com/x/web-interface/view?bvid=$bvid",
            "https://www.bilibili.com/video/$bvid/",
        )
        val data = root["data"]?.jsonObject ?: return emptyList()
        val videoTitle = cleanHtml(data["title"]?.jsonPrimitive?.contentOrNull.orEmpty())
        val owner = data["owner"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
            .ifBlank { "Bilibili" }
        val cover = normalizeUrl(data["pic"]?.jsonPrimitive?.contentOrNull)
        val pages = data["pages"] as? JsonArray

        // 1. 传统多分 P 视频（pages.size > 1）
        if (pages != null && pages.size > 1) {
            return pages.mapIndexedNotNull { idx, elem ->
                val p = elem as? JsonObject ?: return@mapIndexedNotNull null
                val cid = p["cid"]?.jsonPrimitive?.longOrNull ?: return@mapIndexedNotNull null
                val part = cleanHtml(p["part"]?.jsonPrimitive?.contentOrNull.orEmpty())
                val durationSec = p["duration"]?.jsonPrimitive?.longOrNull ?: 0L
                val pageNum = p["page"]?.jsonPrimitive?.intOrNull ?: (idx + 1)
                val displayTitle = if (part.isNotBlank()) "P$pageNum $part" else "P$pageNum $videoTitle"
                Track(
                    sourceId = SOURCE_ID,
                    trackId = "$bvid#$cid",
                    title = displayTitle,
                    artist = owner,
                    album = videoTitle,
                    coverUrl = cover,
                    durationMs = durationSec * 1000L,
                    extras = mapOf(
                        "bvid" to bvid,
                        "cid" to cid.toString(),
                        "page" to pageNum.toString(),
                    ),
                )
            }
        }

        // 2. B 站视频合集（ugc_season）
        if (includeSeasonIfSinglePage) {
            val season = data["ugc_season"]?.jsonObject
            val seasonTitle = cleanHtml(season?.get("title")?.jsonPrimitive?.contentOrNull.orEmpty())
                .ifBlank { videoTitle }
            val sections = season?.get("sections") as? JsonArray
            if (sections != null && sections.isNotEmpty()) {
                val seasonTracks = mutableListOf<Track>()
                sections.forEach { secElem ->
                    val episodes = (secElem as? JsonObject)?.get("episodes") as? JsonArray ?: return@forEach
                    episodes.forEach { epElem ->
                        val ep = epElem as? JsonObject ?: return@forEach
                        val epBvid = ep["bvid"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val epCid = ep["cid"]?.jsonPrimitive?.longOrNull ?: return@forEach
                        if (epBvid.isBlank()) return@forEach
                        val arc = ep["arc"]?.jsonObject
                        val epTitle = cleanHtml(
                            ep["title"]?.jsonPrimitive?.contentOrNull
                                ?: arc?.get("title")?.jsonPrimitive?.contentOrNull
                                ?: videoTitle
                        )
                        val epCover = normalizeUrl(arc?.get("pic")?.jsonPrimitive?.contentOrNull) ?: cover
                        val epDurationSec = ep["page"]?.jsonObject?.get("duration")?.jsonPrimitive?.longOrNull
                            ?: arc?.get("duration")?.jsonPrimitive?.longOrNull
                            ?: 0L
                        seasonTracks += Track(
                            sourceId = SOURCE_ID,
                            trackId = "$epBvid#$epCid",
                            title = epTitle,
                            artist = owner,
                            album = seasonTitle,
                            coverUrl = epCover,
                            durationMs = epDurationSec * 1000L,
                            extras = mapOf(
                                "bvid" to epBvid,
                                "cid" to epCid.toString(),
                            ),
                        )
                    }
                }
                if (seasonTracks.size > 1) {
                    return seasonTracks.distinctBy { it.uid }
                }
            }
        }

        // 3. 普通单 P 视频
        val firstPage = pages?.firstOrNull() as? JsonObject
        val cid = firstPage?.get("cid")?.jsonPrimitive?.longOrNull
            ?: data["cid"]?.jsonPrimitive?.longOrNull
            ?: return emptyList()
        val durationSec = firstPage?.get("duration")?.jsonPrimitive?.longOrNull
            ?: data["duration"]?.jsonPrimitive?.longOrNull
            ?: 0L
        return listOf(
            Track(
                sourceId = SOURCE_ID,
                trackId = "$bvid#$cid",
                title = videoTitle,
                artist = owner,
                album = videoTitle,
                coverUrl = cover,
                durationMs = durationSec * 1000L,
                extras = mapOf(
                    "bvid" to bvid,
                    "cid" to cid.toString(),
                ),
            )
        )
    }

    override suspend fun resolveStream(track: Track): AudioStream = withContext(Dispatchers.IO) {
        val bvid = track.extras["bvid"]
            ?: track.trackId.substringBefore('#')
        var cid = track.extras["cid"]
            ?: track.trackId.substringAfter('#', "").ifBlank { null }

        if (cid == null) {
            ensureSessionAndWbi(forceRefresh = false)
            val viewJson = getJson(
                "https://api.bilibili.com/x/web-interface/view?bvid=$bvid",
                "https://www.bilibili.com/video/$bvid/",
            )
            val viewData = viewJson["data"]?.jsonObject
            cid = viewData?.get("cid")?.jsonPrimitive?.contentOrNull
                ?: (viewData?.get("pages") as? JsonArray)?.firstOrNull()?.jsonObject
                    ?.get("cid")?.jsonPrimitive?.contentOrNull
                ?: error("未能获取视频 $bvid 的分 P cid")
        }

        val params = mapOf(
            "bvid" to bvid,
            "cid" to cid,
            "fnval" to "16",
            "fnver" to "0",
            "fourk" to "1",
        )
        val videoReferer = "https://www.bilibili.com/video/$bvid/"

        var root = runCatching {
            val playUrl = buildSignedWbiUrl("https://api.bilibili.com/x/player/wbi/playurl", params)
            getJson(playUrl, videoReferer)
        }.getOrNull()

        if (root == null || root["code"]?.jsonPrimitive?.intOrNull != 0) {
            root = runCatching {
                val retryUrl = buildSignedWbiUrl(
                    "https://api.bilibili.com/x/player/wbi/playurl",
                    params,
                    forceRefresh = true,
                )
                getJson(retryUrl, videoReferer)
            }.getOrNull()
        }

        val finalRoot = root ?: error("请求 B 站播放接口失败")
        val code = finalRoot["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code != 0) {
            val msg = finalRoot["message"]?.jsonPrimitive?.contentOrNull ?: "code=$code"
            error("B站音频流解析受限：$msg")
        }

        val data = finalRoot["data"]?.jsonObject ?: error("B站未返回播放数据")
        val headers = mapOf(
            "Referer" to videoReferer,
            "User-Agent" to BROWSER_UA,
        )

        // 1. 优先提取 DASH 纯音频轨（按带宽倒序取最佳音质）
        val audioList = data["dash"]?.jsonObject?.get("audio") as? JsonArray
        if (audioList != null && audioList.isNotEmpty()) {
            val bestAudio = audioList
                .mapNotNull { it as? JsonObject }
                .maxByOrNull { it["bandwidth"]?.jsonPrimitive?.longOrNull ?: 0L }

            val audioUrl = bestAudio?.get("baseUrl")?.jsonPrimitive?.contentOrNull
                ?: bestAudio?.get("base_url")?.jsonPrimitive?.contentOrNull
                ?: (bestAudio?.get("backupUrl") as? JsonArray)?.firstOrNull()?.jsonPrimitive?.contentOrNull

            if (!audioUrl.isNullOrBlank()) {
                val bandwidth = bestAudio?.get("bandwidth")?.jsonPrimitive?.longOrNull ?: 0L
                val mime = bestAudio?.get("mimeType")?.jsonPrimitive?.contentOrNull
                    ?: bestAudio?.get("mime_type")?.jsonPrimitive?.contentOrNull
                    ?: "audio/mp4"
                return@withContext AudioStream(
                    url = audioUrl,
                    headers = headers,
                    mimeType = mime,
                    bitrateKbps = (bandwidth / 1000L).toInt().takeIf { it > 0 },
                    expiresAtMs = System.currentTimeMillis() + TimeUnit.HOURS.toMillis(2),
                )
            }
        }

        // 2. 兼容回退：部分老视频仅返回 durl
        val durl = (data["durl"] as? JsonArray)?.firstOrNull()?.jsonObject
            ?.get("url")?.jsonPrimitive?.contentOrNull
            ?: error("未找到可用的音频流地址")

        AudioStream(
            url = durl,
            headers = headers,
            mimeType = "video/mp4",
        )
    }

    private suspend fun buildSignedWbiUrl(
        baseUrl: String,
        params: Map<String, String>,
        forceRefresh: Boolean = false,
    ): String {
        val mixinKey = ensureSessionAndWbi(forceRefresh = forceRefresh)
        val sorted = TreeMap<String, String>()
        params.forEach { (k, v) ->
            sorted[k] = v.replace(Regex("[!'()*]"), "")
        }
        sorted["wts"] = (System.currentTimeMillis() / 1000L).toString()

        val queryString = sorted.entries.joinToString("&") { (k, v) ->
            "${wbiEncode(k)}=${wbiEncode(v)}"
        }
        val wRid = md5Hex(queryString + mixinKey)
        return "$baseUrl?$queryString&w_rid=$wRid"
    }

    private fun wbiEncode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())
            .replace("+", "%20")
            .replace("%7E", "~")

    private fun md5Hex(input: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun getJson(url: String, referer: String): JsonObject {
        val req = Request.Builder()
            .url(url.toHttpUrl())
            .header("User-Agent", BROWSER_UA)
            .header("Referer", referer)
            .header("Origin", referer.trimEnd('/'))
            .header("Accept", "application/json, text/plain, */*")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .build()
        biliClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}: $url")
            val text = resp.body?.string().orEmpty()
            return HttpClientProvider.json.parseToJsonElement(text).jsonObject
        }
    }

    private fun cleanHtml(raw: String): String =
        raw.replace(HTML_TAG_REGEX, "")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .trim()

    private fun normalizeUrl(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return when {
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("http://") -> raw.replaceFirst("http://", "https://")
            else -> raw
        }
    }

    private fun parseDurationText(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val parts = raw.split(":").mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> (parts[0] * 60 + parts[1]) * 1000L
            3 -> (parts[0] * 3600 + parts[1] * 60 + parts[2]) * 1000L
            else -> 0L
        }
    }
}
