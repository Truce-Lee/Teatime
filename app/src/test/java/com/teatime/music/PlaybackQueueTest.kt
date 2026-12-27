package com.teatime.music

import com.teatime.music.domain.model.PlayRepeatMode
import com.teatime.music.player.Advance
import com.teatime.music.player.advance
import com.teatime.music.player.PlaybackQueue
import com.teatime.music.player.PlaybackUiState
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class PlaybackQueueTest {
    private val a = song("a")
    private val b = song("b")
    private val c = song("c")
    private val tracks = listOf(a, b, c)
    private val queue = PlaybackQueue(tracks, 2)
    private val chapterState = PlaybackUiState(playlist = PlaybackQueue(listOf(a), 0),
        currentTrack = b, currentTrackChapters = listOf(b, c), currentChapterIndex = 0)

    @Test fun earlierSongMovesAfterCurrent() {
        val result = queue.insertNext(a)
        assertEquals(listOf(b, c, a), result.tracks)
        assertEquals(c, result.current)
        assertEquals(a, result.next(false))
    }

    @Test fun insertCurrentIsNoOp() = assertSame(queue, queue.insertNext(c))
    @Test fun selectDeduplicatesAndRefreshes() {
        val saved = b.copy(trimStartMs = 3000)
        assertEquals(PlaybackQueue(listOf(a, saved, c), 1), queue.select(saved, tracks + b))
    }
    @Test fun selectAbsentAppends() = assertEquals(a, PlaybackQueue(listOf(b), 0).select(a).current)
    @Test fun removeEarlierPreservesCursor() = assertEquals(PlaybackQueue(listOf(b, c), 1), queue.remove(a.uid))
    @Test fun removeCurrentClearsCursor() = assertEquals(-1, queue.remove(c.uid).index)
    @Test fun previousWraps() = assertEquals(c, queue.select(a).previous())
    @Test fun nextWraps() = assertEquals(a, queue.next(false))
    @Test fun emptyQueueHasNoNext() = assertNull(PlaybackQueue().next(true))
    @Test fun emptyQueueHasNoPrevious() = assertNull(PlaybackQueue().previous())
    @Test fun enqueueBeforeFirstPlay() = assertEquals(a, PlaybackQueue().insertNext(a).next(false))
    @Test fun shuffleKeepsSingleSong() = assertEquals(a, PlaybackQueue().select(a).next(true))
    @Test fun shuffleAvoidsCurrent() {
        val random = Random(16)
        repeat(100) { assertNotEquals(c, queue.next(true, random)) }
    }
    @Test fun disabledAutoDoesNotAdvanceChapter() = assertEquals(Advance.Replay,
        chapterState.copy(autoPlayNextChapter = false).advance(false))
    @Test fun manualStillAdvancesChapter() = assertEquals(Advance.Chapter(c),
        chapterState.copy(autoPlayNextChapter = false).advance(true))
    @Test fun manualWrapsChapters() = assertEquals(Advance.Chapter(b), chapterState.copy(currentChapterIndex = 1).advance(true))
    @Test fun multiSongManualSkipsParent() = assertEquals(Advance.Song(b), chapterState.copy(playlist = queue.select(a)).advance(true))
    @Test fun autoPrefersChapterToNextSong() = assertEquals(Advance.Chapter(c), chapterState.copy(playlist = queue.select(a)).advance(false))
    @Test fun afterLastChapterMovesToNextSong() = assertEquals(Advance.Song(b),
        chapterState.copy(playlist = queue.select(a), currentChapterIndex = 1).advance(false))
    @Test fun singleLoopWinsOverAutoChapter() = assertEquals(Advance.Replay,
        chapterState.copy(repeatMode = PlayRepeatMode.SINGLE_LOOP).advance(false))
    @Test fun emptyStateStops() = assertEquals(Advance.Stop, PlaybackUiState().advance(false))
    @Test fun randomizedEditsPreserveParentAndUniqueIds() {
        val random = Random(2026)
        var state = queue
        repeat(1000) {
            val item = song(random.nextInt(25).toString())
            state = if (random.nextBoolean()) state.insertNext(item) else state.remove(item.uid)
            assertEquals(c, state.current)
            assertEquals(state.tracks.size, state.tracks.distinctBy { it.uid }.size)
        }
    }
}
