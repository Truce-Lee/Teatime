package com.teatime.music

import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.teatime.music.data.local.AppDatabase
import com.teatime.music.data.repository.LibraryRepository
import com.teatime.music.data.repository.LyricRepository
import com.teatime.music.domain.model.AudioStream
import com.teatime.music.domain.model.Track
import com.teatime.music.player.PlayerController
import com.teatime.music.source.MusicSource
import com.teatime.music.source.SourceRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackIntegrationTest {
    @Test fun failedSwitchKeepsPlayingItemAndQueue() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TeatimeApp
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        val file = File.createTempFile("silence", ".wav", app.cacheDir)
        // 20 s of silence, PCM mono. No audio asset, network or external storage needed.
        val size = 20 * 16000
        file.writeBytes(ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(size + 36); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(1); putInt(8000); putInt(16000)
            putShort(2); putShort(16); put("data".toByteArray()); putInt(size)
        }.array())
        val source = object : MusicSource {
            override val lyricsOffline = true
            override val id = "fixture"
            override val displayName = id
            override val description = id
            override suspend fun searchTracks(query: String, page: Int) = emptyList<Track>()
            override suspend fun resolveStream(track: Track): AudioStream {
                if (track.trackId == "bad") error("failed")
                return AudioStream(Uri.fromFile(file).toString())
            }
            override suspend fun getLyric(track: Track) = "[00:01]test"
        }
        val registry = SourceRegistry().apply { register(source) }
        val player = withContext(Dispatchers.Main) {
            PlayerController(app, registry, LibraryRepository(db), app.container.appPreferences,
                LyricRepository(db.lyricDao(), registry, app.container.lyricProvider, online = { false }))
        }
        val first = Track(source.id, "ok", "First", "Fixture")
        val second = first.copy(trackId = "bad")
        try {
            withTimeout(15000) {
                withContext(Dispatchers.Main) { player.playTrack(first, listOf(first, second)) }
                val loaded = player.state.first { it.currentTrack == first || it.errorMessage != null }
                assertNull(loaded.errorMessage)
                player.state.first { it.isPlaying || it.errorMessage != null }.also { assertNull(it.errorMessage) }
                val lyric = player.lyrics.state.first { it.result.document != null }
                assertEquals("test", lyric.result.document!!.lines.single().text)
                withContext(Dispatchers.Main) { player.skipNext() }
                val failed = player.state.first { it.errorMessage != null }
                assertEquals(lyric, player.lyrics.state.value)
                assertEquals(first, failed.currentTrack)
                assertEquals(first, failed.playlist.current)
                assertNull(failed.requestedTrack)
                assertTrue(failed.isPlaying)
            }
        } finally {
            withContext(Dispatchers.Main) { player.clearQueue() }
            file.delete()
            db.close()
        }
    }
}
