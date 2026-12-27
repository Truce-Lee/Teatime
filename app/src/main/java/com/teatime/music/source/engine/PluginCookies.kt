package com.teatime.music.source.engine

import kotlinx.serialization.Serializable
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.ResponseBody

/** The user, not plugin code or repository metadata, chooses a single HTTPS origin. */
@Serializable
@ConsistentCopyVisibility
data class CookieGrant private constructor(val host: String, private val raw: String) {
    fun cookies(url: HttpUrl): List<Cookie> {
        if (!url.isHttps || url.host != host || url.port != 443) return emptyList()
        return raw.split(';').filter { it.isNotBlank() }.map { pair ->
            require('=' in pair) { "Cookie 格式应为 key=value" }
            Cookie.Builder().hostOnlyDomain(host).path("/").secure().httpOnly()
                .name(pair.substringBefore('=').trim().also { require(it.isNotBlank()) })
                .value(pair.substringAfter('=').trim()).build()
        }
    }

    override fun toString() = "CookieGrant($host, [redacted])"

    companion object {
        fun create(domain: String, raw: String): CookieGrant {
            val input = domain.trim().removePrefix("https://").removeSuffix("/")
            require(input.isNotBlank() && input.none { it in "@:/?#*\\" }) { "请输入准确的 HTTPS 主机名" }
            val url = "https://$input/".toHttpUrlOrNull() ?: error("域名无效")
            require(raw.length <= 8192 && raw.all { it.code in 32..126 }) { "Cookie 格式或长度无效" }
            return CookieGrant(url.host, raw.trim()).also { require(it.cookies(url).isNotEmpty()) }
        }
    }
}

/** Never copy a user grant into the session jar. Revocation applies on the very next request. */
internal class PluginCookies(private val grant: () -> CookieGrant? = { null }) : CookieJar {
    private val session = mutableListOf<Cookie>()

    @Synchronized override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val now = System.currentTimeMillis()
        for (cookie in cookies) {
            session.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
            if (cookie.expiresAt > now) session.add(cookie)
            if (session.size > 128) session.removeAt(0)
        }
    }

    @Synchronized override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        session.removeAll { it.expiresAt <= now }
        val user = grant()?.cookies(url).orEmpty()
        return user + session.filter { cookie -> cookie.matches(url) && user.none { it.name == cookie.name } }
            .sortedByDescending { it.path.length }
    }

    fun authorizedHeaders(url: String): Map<String, String> {
        val target = url.toHttpUrlOrNull() ?: return emptyMap()
        val user = grant()?.cookies(target).orEmpty()
        return if (user.isEmpty()) emptyMap() else mapOf("Cookie" to user.joinToString("; ") { "${it.name}=${it.value}" })
    }

    @Synchronized fun clear() = session.clear()

    fun put(domain: String, name: String, value: String) {
        val host = domain.trimStart('.')
        val url = "https://$host/".toHttpUrlOrNull() ?: return
        val cookie = Cookie.parse(url, "$name=$value; Domain=$host; Path=/") ?: return
        saveFromResponse(url, listOf(cookie))
    }
}

internal fun ResponseBody.limitedText(maxBytes: Long = 4L * 1024 * 1024): String {
    check(contentLength() <= maxBytes && !source().request(maxBytes + 1)) { "响应体超过大小限制" }
    return string()
}
