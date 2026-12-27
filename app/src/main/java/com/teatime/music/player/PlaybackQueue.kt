package com.teatime.music.player

import com.teatime.music.domain.model.PlayRepeatMode
import com.teatime.music.domain.model.Track
import kotlin.random.Random

/** The cursor refers to the parent in the queue, not a chapter or a fallback stream. */
data class PlaybackQueue(val tracks: List<Track> = emptyList(), val index: Int = -1) {
    val current get() = tracks.getOrNull(index)

    fun select(track: Track, replacement: List<Track>? = null): PlaybackQueue {
        val items = ((replacement ?: tracks) + track).distinctBy { it.uid }
        return PlaybackQueue(items.map { if (it.uid == track.uid) track else it },
            items.indexOfFirst { it.uid == track.uid })
    }

    fun insertNext(track: Track): PlaybackQueue {
        if (track.uid == current?.uid) return this
        val items = tracks.filterNot { it.uid == track.uid }.toMutableList()
        val cursor = items.indexOfFirst { it.uid == current?.uid }
        items.add(cursor + 1, track)
        return PlaybackQueue(items, cursor)
    }

    fun remove(uid: String): PlaybackQueue {
        val items = tracks.filterNot { it.uid == uid }
        return PlaybackQueue(items, items.indexOfFirst { it.uid == current?.uid })
    }

    fun next(shuffle: Boolean, random: Random = Random.Default): Track? {
        if (tracks.isEmpty()) return null
        val offset = if (shuffle && tracks.size > 1 && index >= 0) random.nextInt(1, tracks.size) else 1
        return tracks[(index + offset) % tracks.size]
    }

    fun previous(): Track? = if (index <= 0) tracks.lastOrNull() else tracks[index - 1]
}

internal sealed interface Advance {
    data object Replay : Advance
    data object Stop : Advance
    data class Chapter(val track: Track) : Advance
    data class Song(val track: Track) : Advance
}

internal fun PlaybackUiState.advance(manual: Boolean): Advance {
    if (queue.isEmpty()) return Advance.Stop
    if (!manual && repeatMode == PlayRepeatMode.SINGLE_LOOP) return Advance.Replay
    val chapters = currentTrackChapters
    if (chapters.size > 1) {
        val next = chapters.getOrNull(currentChapterIndex + 1)
        if (manual && queue.size == 1) return Advance.Chapter(next ?: chapters.first())
        if (!manual && autoPlayNextChapter && next != null) return Advance.Chapter(next)
        if (!manual && !autoPlayNextChapter && queue.size == 1) return Advance.Replay
    }
    return playlist.next(repeatMode == PlayRepeatMode.SHUFFLE)?.let(Advance::Song) ?: Advance.Stop
}
