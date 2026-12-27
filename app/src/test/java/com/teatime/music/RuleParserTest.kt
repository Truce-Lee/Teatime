package com.teatime.music

import com.teatime.music.source.engine.RuleBasedMusicSource
import com.teatime.music.source.engine.SourceRule
import com.teatime.music.source.repo.RepoRuleItem
import com.teatime.music.source.repo.RuleRepositoryClient
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class RuleParserTest {
    // Local fixtures only. Never contact an external music service in tests.
    private fun client(text: String, code: Int = 200) = OkHttpClient.Builder().addInterceptor { chain ->
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
            .body(text.toResponseBody()).build()
    }.build()
    private val url = "https://example.org/feed.xml"
    private val rule = SourceRule("feed", "Feed", type = "rss", baseUrl = url)
    private val xml = """<rss><channel><title>Channel</title><item><title>Episode</title>
        <itunes:duration>01:02:03</itunes:duration><enclosure url="https://example.org/file.mp3"/></item>
        <item><title>No audio</title></item></channel></rss>"""
    private val rss = RuleBasedMusicSource(rule, client(xml))
    @Test fun missingAudioIgnored() = runTest { assertEquals(1, rss.searchTracks("").size) }
    @Test fun durationAndChannelParsed() = runTest {
        val track = rss.searchTracks("episode").single()
        assertEquals(3723000L, track.durationMs)
        assertEquals("Channel", track.artist)
    }
    @Test fun noSecondPage() = runTest { assertTrue(rss.searchTracks("", 2).isEmpty()) }
    @Test fun unmatchedQueryEmpty() = runTest { assertTrue(rss.searchTracks("other").isEmpty()) }
    @Test fun rssUsesOriginalUrl() = runTest {
        assertEquals("https://example.org/file.mp3", rss.resolveStream(rss.searchTracks("").single()).url)
    }
    @Test fun htmlResolvesRelativeLinkAndAudio() = runTest {
        val html = """<li><a href="/track/1">Song</a></li><audio src="/audio.mp3"></audio>"""
        val source = RuleBasedMusicSource(rule.copy(type = "html", searchUrlTemplate = "https://example.org/?q=@keyword",
            listSelector = "li", titleSelector = "a", linkSelector = "a"), client(html))
        val song = source.searchTracks("a b").single()
        assertEquals("https://example.org/track/1", song.trackId)
        assertEquals("https://example.org/audio.mp3", source.resolveStream(song).url)
    }
    @Test fun repositoryIdMustMatch() = runTest {
        val item = RepoRuleItem("different", "Source", rule = rule)
        assertTrue(RuleRepositoryClient(client("")).fetchRuleDetail(item).isFailure)
    }
    @Test fun relativeRuleLink() = runTest {
        val json = """{"rules":[{"id":"a","name":"A","ruleUrl":"plugins/a.js"}]}"""
        val index = RuleRepositoryClient(client(json)).fetchRepositoryIndex("https://example.org/repo/index.json").getOrThrow()
        assertEquals("https://example.org/repo/plugins/a.js", index.rules.single().ruleUrl)
    }
    @Test fun brokenRepoReported() = runTest {
        assertTrue(RuleRepositoryClient(client("", 503)).fetchRepositoryIndex(url).isFailure)
    }
    @Test fun externalStreamsRequireWebUrls() = runTest {
        val track = song("1").copy(extras = mapOf("audioUrl" to "file:///not-a-stream"))
        assertTrue(attempt { rss.resolveStream(track) }.isFailure)
    }
}
