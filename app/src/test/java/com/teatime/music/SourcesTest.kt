package com.teatime.music

import com.teatime.music.source.SourceRegistry
import com.teatime.music.source.sameRecording
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class SourcesTest {
    private val original = song("x", "failed")
    private val replacement = original.copy(sourceId = "good")
    private val broken = FakeSource("failed", resolve = { error("unavailable") })
    private val good = FakeSource("good", search = { listOf(song("wrong", "good"), replacement) })
    private val registry = SourceRegistry(500).apply { register(broken); register(good) }

    @Test fun fallbackSkipsWrongFirstResult() = runTest {
        assertEquals(replacement, registry.resolveStreamWithFallback(original).getOrThrow().first)
    }
    @Test fun trimsSurviveFallback() = runTest {
        val result = registry.resolveStreamWithFallback(original.copy(trimStartMs = 50)).getOrThrow()
        assertEquals(50L, result.first.trimStartMs)
    }
    @Test fun downloadsNeverFallback() = runTest { assertTrue(registry.resolveOriginal(original).isFailure) }
    @Test fun disabledSourceNotInFallback() = runTest {
        registry.setEnabled("good", false)
        assertTrue(registry.resolveStreamWithFallback(original).isFailure)
    }
    @Test fun disabledSourceNotSearchedByFilter() = runTest {
        registry.setEnabled("good", false)
        assertTrue(registry.searchAllTracks("x", "good").isEmpty())
    }
    @Test fun slowSourceDoesNotHideOthers() = runTest {
        registry.register(FakeSource("slow", search = { delay(2000); emptyList() }))
        val outcome = registry.searchAllTracksWithErrors("query")
        assertEquals(2, outcome.tracks.size)
        assertEquals(setOf("slow"), outcome.errors.keys)
    }
    @Test fun sourceErrorsReported() = runTest {
        registry.register(FakeSource("offline", search = { error("no connection") }))
        assertEquals("no connection", registry.searchAllTracksWithErrors("x").errors["offline"])
    }
    @Test fun cancellationIsNotFallback() = runTest {
        registry.register(FakeSource("failed", resolve = { throw CancellationException() }))
        try { registry.resolveStreamWithFallback(original); fail("expected cancellation") }
        catch (_: CancellationException) { }
    }
    @Test fun builtinCannotBeReplacedByPlugin() {
        assertThrows(IllegalArgumentException::class.java) { registry.register(FakeSource("good"), isCustomRule = true) }
        assertSame(good, registry.getSource("good"))
    }
    @Test fun titleIsCaseInsensitive() = assertTrue(original.sameRecording(replacement.copy(title = " TITLE X ")))
    @Test fun artistIsRequired() = assertFalse(original.sameRecording(replacement.copy(artist = "")))
    @Test fun wrongArtistRejected() = assertFalse(original.sameRecording(replacement.copy(artist = "Other")))
    @Test fun liveVersionRejected() = assertFalse(original.sameRecording(replacement.copy(title = "Title x (Live)")))
    @Test fun stationRejected() = assertFalse(original.sameRecording(replacement.copy(sourceId = "radio_browser")))
    @Test fun pluginLiveFlagRejected() = assertFalse(original.sameRecording(replacement.copy(extras = mapOf("isLive" to "true"))))
    @Test fun durationTolerance() = assertTrue(original.sameRecording(replacement.copy(durationMs = 185000)))
    @Test fun differentDurationRejected() = assertFalse(original.sameRecording(replacement.copy(durationMs = 185001)))
}
