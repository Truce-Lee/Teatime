package com.teatime.music

import com.teatime.music.domain.model.AudioStream
import com.teatime.music.domain.model.Track
import com.teatime.music.source.MusicSource

internal fun song(id: String, source: String = "test") = Track(source, id, "Title $id", "Artist", durationMs = 180000)

internal class FakeSource(
    override val id: String,
    val search: suspend (String) -> List<Track> = { emptyList() },
    val resolve: suspend (Track) -> AudioStream = { AudioStream("https://example.org/${it.trackId}.mp3") },
) : MusicSource {
    override val displayName = id
    override val description = id
    override suspend fun searchTracks(query: String, page: Int) = search(query)
    override suspend fun resolveStream(track: Track) = resolve(track)
}
