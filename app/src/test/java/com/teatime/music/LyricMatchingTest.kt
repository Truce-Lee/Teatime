package com.teatime.music

import com.teatime.music.domain.model.*
import com.teatime.music.source.lyrics.*
import java.nio.charset.Charset
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class LyricDocumentTest {
    @Test fun mergedTranslationsAndRepeatedTags() {
        val text = "\uFEFF[00:03][00:05.07]A\n[00:03]B\n[00:03]A\n[offset:+200]"
        assertEquals(listOf(LyricLine(2800, "A\nB"), LyricLine(4870, "A")), LrcParser.parse(text))
    }
    @Test fun negativeHeaderDelays() = assertEquals(1750L, LrcParser.parse("[offset:-750]\n[00:01]x").single().timeMs)
    @Test fun threeDigitMinutes() = assertEquals(6000100L, LrcParser.parse("[100:00.1]x").single().timeMs)
    @Test fun plainTextIsNotFakeTimedLyrics() {
        assertTrue(LrcParser.parse("foo").isEmpty())
        assertEquals(listOf("foo", "bar"), LrcParser.document("[ti:test]\nfoo\n\nbar")!!.plain)
    }
    @Test fun metadataOnlyIsInvalid() = assertNull(LrcParser.document("[ar:abc]\n[offset:123]\n[00:00]"))
    @Test fun limitsRepeatedTags() = assertNull(LrcParser.document("[00:01]".repeat(129) + "abc"))
    @Test fun bomAndLegacyCharsets() {
        val sample = "[00:01]测试"
        listOf(Charsets.UTF_8, Charsets.UTF_16, Charset.forName("GB18030")).forEach {
            assertEquals(sample, LyricFile.read(sample.byteInputStream(it)))
        }
    }
    @Test fun rejectsBinaryAndOversize() {
        assertTrue(runCatching { LyricFile.read(byteArrayOf(0, 1, 2).inputStream()) }.isFailure)
        assertTrue(runCatching { LyricFile.read(ByteArray(MAX_LYRIC_BYTES + 1).inputStream()) }.isFailure)
    }
    @Test fun timelineIsReversible() {
        val lines = LrcParser.parse("[00:12]x\n[00:15]y")
        val timeline = LyricTimeline(10000, 500, false)
        assertEquals(-1, timeline.active(lines, 1499))
        assertEquals(0, timeline.active(lines, 1500))
        assertEquals(1, timeline.active(lines, 4500))
        assertEquals(4500L, timeline.seek(15000, 5000))
        assertEquals(0L, timeline.seek(1000, 5000))
        assertEquals(5000L, timeline.seek(17000, 5000))
        assertEquals(14500L, timeline.copy(clipRelative = true).seek(15000, 0))
    }
}

class LyricMatchingTest {
    private val source = LrclibLyricProvider()
    private val track = Track("demo", "abc", "星港", "月桥", "白昼", durationMs = 201000)
    private val query = TrackMetadataParser.parse(track)
    private val candidate = LyricCandidate("1", track.title, track.artist, track.album, track.durationMs)
    private fun score(c: LyricCandidate, q: LyricQuery = query) = LyricRanking.score(q, source, c)
    private fun parse(title: String, artist: String = "上传者") = TrackMetadataParser.parse(track.copy(title = title, artist = artist))
    @Test fun removeBadgesAndQualityNoise() = assertEquals(query, parse("【4K修复】月桥 - 星港 官方MV 高清无损音质"))
    @Test fun extractCjkQuotedTitles() {
        assertEquals(query, parse("月桥《星港》高清完整版"))
        assertEquals(query, parse("月桥「星港」Official Music Video"))
    }
    @Test fun reverseWhenArtistKnownOrPartNumber() {
        assertEquals(query, parse("【P03】星港 - 月桥"))
        assertEquals(query, parse("星港 - 月桥", "月桥"))
    }
    @Test fun preserveDashVersionSuffix() {
        val value = parse("星港 - Live (Official Music Video)", "月桥")
        assertEquals("星港 - Live", value.title)
        assertEquals("月桥", value.artist)
    }
    @Test fun preserveTitleParentheses() = assertEquals("星港(冬)", parse("星港（冬）").title)
    @Test fun normalizeWidthAndCase() = assertEquals("abc", TrackMetadataParser.key("Ａb－Ｃ"))
    @Test fun exactScore() = assertEquals(100, score(candidate).score)
    @Test fun wrongArtistCannotBeAutomatic() = assertNull(LyricRanking.automatic(listOf(score(candidate.copy(artist = "其他")))))
    @Test fun wrongDurationCannotBeAutomatic() = assertNull(LyricRanking.automatic(listOf(score(candidate.copy(durationMs = 300000)))))
    @Test fun versionsAreNotStripped() {
        for (version in listOf("Live", "Cover", "Remix", "伴奏", "TV Size", "Full Version")) {
            val q = parse("月桥 - 星港 ($version)")
            assertTrue(q.title.contains(version))
            assertNull(LyricRanking.automatic(listOf(score(candidate, q))))
        }
    }
    @Test fun titleAloneCannotBind() {
        val q = parse("星港", "未知歌手").copy(durationMs = 0)
        assertNull(LyricRanking.automatic(listOf(score(candidate, q))))
    }
    @Test fun missingDurationRequiresLead() {
        val uncertain = score(candidate.copy(durationMs = 0))
        assertEquals(uncertain, LyricRanking.automatic(listOf(uncertain)))
        assertNull(LyricRanking.automatic(listOf(uncertain, uncertain)))
    }
    @Test fun clipDurationChangesTimeBase() {
        val q = TrackMetadataParser.parse(track.copy(trimStartMs = 21000, trimEndMs = 51000))
        assertTrue(score(candidate.copy(durationMs = 30000), q).clipRelative)
        assertFalse(score(candidate, q).clipRelative)
    }
    @Test fun lrclibStructuredThenLooseAndFractionalSeconds() = runBlocking {
        val urls = mutableListOf<okhttp3.HttpUrl>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            urls += chain.request().url
            val body = if (urls.size == 1) "[]" else """[
                {"id":1,"trackName":"Test","duration":2.125,"plainLyrics":"plain"},
                {"id":2,"trackName":"Demo","instrumental":true},
                {"id":3,"trackName":"Test","syncedLyrics":"[00:00]test"},
                {"id":4,"trackName":"Empty"}]"""
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body(body.toResponseBody()).build()
        }.build()
        val found = LrclibLyricProvider(client).searchLyrics(query)
        assertEquals(track.title, urls[0].queryParameter("track_name"))
        assertEquals(track.artist, urls[0].queryParameter("artist_name"))
        assertEquals("星港 月桥", urls[1].queryParameter("q"))
        assertEquals(2125L, found.first().durationMs)
        assertEquals(listOf("文本", "纯音乐", "同步"), found.map { it.kind })
    }
}
