package com.teatime.music

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.teatime.music.data.local.AppDatabase
import com.teatime.music.data.local.LyricEntity
import com.teatime.music.data.local.LyricTiming
import com.teatime.music.data.repository.LyricRepository
import com.teatime.music.domain.model.Track
import com.teatime.music.player.LyricController
import com.teatime.music.source.SourceRegistry
import com.teatime.music.source.engine.QuickJsMusicSource
import com.teatime.music.source.lyrics.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LyricIntegrationTest {
    private lateinit var db: AppDatabase
    private val track = Track("test", "one", "Fixture", "Demo", durationMs = 30000)
    private val registry = SourceRegistry()
    private var count = 0
    private var enabled = true
    private val fixture = object : LyricSource {
        override val displayName = "Mock"
        override suspend fun searchLyrics(query: LyricQuery): List<LyricCandidate> {
            count++
            val first = LyricCandidate("id", query.title, query.artist, durationMs = 30000, syncedLyrics = "[00:01]auto")
            return listOf(first.copy(id = "wrong", artist = "Other", plainLyrics = "wrong", syncedLyrics = null), first, first)
        }
    }
    private fun repository(source: LyricSource = fixture, timeout: Long = 5000) =
        LyricRepository(db.lyricDao(), registry, source, online = { enabled }, timeoutMs = timeout)

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
    }
    @After fun close() = db.close()

    @Test fun automaticCacheDoesNotReplaceManualBindingOrTiming() = runBlocking {
        val repo = repository()
        assertEquals("auto", repo.load(track).document!!.lines.single().text)
        assertNotNull(repo.load(track).document)
        assertEquals(1, count)
        val timing = LyricTiming(track.uid, -1500, true)
        repo.saveTiming(timing)
        repo.import(track.uid, "manual")
        assertTrue(runCatching { repo.import(track.uid, "[ti:empty]") }.isFailure)
        val restored = repository()
        assertEquals("manual", restored.load(track, refresh = true).document!!.plain.single())
        assertEquals(1, restored.clearCache())
        enabled = false
        assertTrue(restored.load(track).manual)
        assertEquals(timing, restored.timing(track.uid))
        assertEquals(0L, restored.timing("test:two").offsetMs)
        restored.unbind(track.uid)
        assertNull(restored.load(track).document)
        assertTrue(runCatching { restored.search(LyricQuery("demo")) }.isFailure)
        assertEquals(1, count)
    }

    @Test fun expiredAutoCacheAndLiveStreams() = runBlocking {
        val repo = repository()
        db.lyricDao().save(LyricEntity(track.uid, false, "stale", "old", false, false, 1))
        assertEquals("Mock", repo.load(track).origin)
        assertNull(repo.load(track.copy(sourceId = "radio_browser")).document)
        assertEquals(1, count)
    }

    @Test fun manualVersionOverridesSortedCandidates() = runBlocking {
        val repo = repository()
        val choices = repo.search(TrackMetadataParser.parse(track))
        assertEquals(listOf("id", "wrong"), choices.map { it.candidate.id })
        repo.select(track.uid, choices.last())
        enabled = false
        assertEquals("wrong", repo.load(track).document!!.plain.single())
    }

    @Test fun lyricsOnlyJsPluginIsolatedFromAudioAndTimesOutIndependently() = runBlocking {
        val rule = QuickJsMusicSource.inspectScriptToRule("""
            module.exports = {
                id:'lyric-fixture', name:'Lyric fixture', capabilities:{audio:false,lyrics:true},
                async searchLyrics(q) {
                    if (q.localFilePath || q.extras || q.trackId) throw new Error('leak');
                    return [{id:'one', title:q.title, artist:q.artist, durationMs:q.durationMs}];
                },
                async resolveLyrics(c) { return '[00:02]' + c.id; },
                async searchTracks() { throw new Error('not audio'); }
            };
        """.trimIndent())
        val plugin = QuickJsMusicSource(rule)
        registry.register(plugin, isCustomRule = true)
        assertTrue(registry.getEnabledSources().isEmpty())
        assertTrue(registry.searchAllTracksWithErrors("test").errors.isEmpty())
        assertEquals(1, registry.testSource(plugin.id).trackCount)
        val slow = object : LyricSource {
            override val displayName = "Timeout"
            override suspend fun searchLyrics(query: LyricQuery): List<LyricCandidate> = awaitCancellation()
        }
        val repo = repository(slow, 1000)
        val outcome = repo.load(track.copy(localFilePath = "/private/fixture"))
        assertEquals("one", outcome.document!!.lines.single().text)
        val match = repo.search(TrackMetadataParser.parse(track)).single()
        registry.setEnabled(plugin.id, false)
        assertTrue(registry.lyricSources().isEmpty())
        assertTrue(runCatching { repo.select(track.uid, match) }.isFailure)
    }

    @Test fun localImportSupersedesInFlightSearchAndSurvivesReload() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val slow = object : LyricSource {
            override val displayName = "Slow"
            override suspend fun searchLyrics(query: LyricQuery): List<LyricCandidate> {
                started.complete(Unit)
                awaitCancellation()
            }
        }
        val controller = LyricController(this, repository(slow))
        withTimeout(5000) {
            controller.start(track)
            started.await()
            controller.importFile(track.uid) { "[00:01]local".byteInputStream() }
            val bound = controller.state.first { !it.loading }
            assertTrue(bound.result.manual)
            assertEquals("local", bound.result.document!!.lines.single().text)
            enabled = false
            controller.onlineChanged()
            assertEquals(bound, controller.state.first { !it.loading })
            controller.reload(track.uid, unbind = true)
            assertNull(controller.state.first { !it.loading }.result.document)
        }
    }

    @Test fun disablingOnlineStopsActiveLookup() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val source = object : LyricSource {
            override val displayName = "Slow"
            override suspend fun searchLyrics(query: LyricQuery): List<LyricCandidate> {
                started.complete(Unit)
                try { awaitCancellation() } finally { cancelled.complete(Unit) }
            }
        }
        val controller = LyricController(this, repository(source))
        withTimeout(5000) {
            controller.start(track)
            started.await()
            enabled = false
            controller.onlineChanged()
            cancelled.await()
            assertTrue(controller.state.first { !it.loading }.result.message.contains("已关闭"))
        }
    }

    @Test fun switchingTracksCancelsSearchAndDiscardsLateFileResult() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val slow = object : LyricSource {
            override val displayName = "Slow"
            override suspend fun searchLyrics(query: LyricQuery): List<LyricCandidate> {
                started.complete(Unit)
                try { awaitCancellation() } finally { cancelled.complete(Unit) }
            }
        }
        val controller = LyricController(this, repository(slow))
        val next = track.copy(trackId = "chapter2")
        repository().import(next.uid, "second")
        withTimeout(5000) {
            controller.start(track)
            started.await()
            controller.start(next)
            cancelled.await()
            controller.importFile(track.uid) { error("stale picker must not open") }
            val state = controller.state.first { !it.loading }
            assertNull(state.error)
            assertEquals("second", state.result.document!!.plain.single())
            controller.start(null)
            assertNull(controller.state.value.result.document)
        }
    }
}
