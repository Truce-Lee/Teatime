package com.teatime.music

import com.teatime.music.source.engine.CookieGrant
import com.teatime.music.source.engine.PluginCookies
import com.teatime.music.source.engine.limitedText
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class PluginCookiesTest {
    private val url = "https://api.example.co.uk/music".toHttpUrl()
    private var grant: CookieGrant? = CookieGrant.create("api.example.co.uk", "session=abc==; uid=123;")
    private val jar = PluginCookies { grant }
    private fun load(target: String) = jar.loadForRequest(target.toHttpUrl())
    @Test fun scopedHost() = assertEquals(listOf("abc==", "123"), jar.loadForRequest(url).map { it.value })
    @Test fun grantRedacted() = assertFalse(grant.toString().contains("abc"))
    @Test fun noHttp() = assertTrue(load("http://api.example.co.uk").isEmpty())
    @Test fun noSibling() = assertTrue(load("https://www.example.co.uk").isEmpty())
    @Test fun noChild() = assertTrue(load("https://www.api.example.co.uk").isEmpty())
    @Test fun noOtherPort() = assertTrue(load("https://api.example.co.uk:8080").isEmpty())
    @Test fun revokingRemovesCredential() {
        assertEquals(2, jar.loadForRequest(url).size)
        grant = null
        assertTrue(jar.loadForRequest(url).isEmpty())
    }
    @Test fun newGrantReplacesOld() {
        grant = CookieGrant.create("https://api.example.co.uk/", "x=y")
        assertEquals("x", jar.loadForRequest(url).single().name)
    }
    @Test fun malformedHostRejected() {
        listOf("", "*.example.org", "http://example.org", "example.org/path", "user@example.org").forEach {
            assertThrows(IllegalArgumentException::class.java) { CookieGrant.create(it, "x=y") }
        }
    }
    @Test fun invalidHeaderRejected() {
        assertThrows(IllegalArgumentException::class.java) { CookieGrant.create("example.org", "x=y\n") }
    }
    @Test fun sessionMatchingIncludesPathAndSecure() {
        grant = null
        jar.saveFromResponse(url, listOf(Cookie.parse(url, "x=y; Secure; Path=/music")!!))
        assertEquals(1, jar.loadForRequest(url).size)
        assertTrue(load("https://api.example.co.uk/other").isEmpty())
        assertTrue(load("http://api.example.co.uk/music").isEmpty())
    }
    @Test fun deletionExpiresCookie() {
        grant = null
        jar.saveFromResponse(url, listOf(Cookie.parse(url, "x=y")!!, Cookie.parse(url, "x=y; Max-Age=0")!!))
        assertTrue(jar.loadForRequest(url).isEmpty())
    }
    @Test fun clearSessionDoesNotAlterUserAuthorization() {
        jar.put("api.example.co.uk", "a", "b")
        assertEquals(3, jar.loadForRequest(url).size)
        jar.clear()
        assertEquals(2, jar.loadForRequest(url).size)
    }
    @Test fun limitAcceptsExactLength() = assertEquals("abcd", "abcd".toResponseBody().limitedText(4))
    @Test fun limitRejectsExtraBytes() {
        assertThrows(IllegalStateException::class.java) { "abcde".toResponseBody().limitedText(4) }
    }

    @Test fun playbackHeadersReflectRevocationWithoutReResolving() {
        assertEquals("session=abc==; uid=123", jar.authorizedHeaders(url.toString())["Cookie"])
        grant = null
        assertTrue(jar.authorizedHeaders(url.toString()).isEmpty())
    }
    @Test fun playbackDoesNotSendCookieToCdn() {
        assertTrue(jar.authorizedHeaders("https://cdn.example.co.uk/music").isEmpty())
        assertTrue(jar.authorizedHeaders("file:///local").isEmpty())
    }
}
