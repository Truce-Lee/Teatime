package com.teatime.music

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.teatime.music.data.local.AppDatabase
import com.teatime.music.data.repository.LibraryRepository
import com.teatime.music.domain.model.Track
import com.teatime.music.source.engine.QuickJsMusicSource
import com.teatime.music.source.engine.CookieGrant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryIntegrationTest {
    private lateinit var db: AppDatabase
    private lateinit var library: LibraryRepository
    private val song = Track("source", "one", "Song", "Artist")

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
        library = LibraryRepository(db)
    }
    @After fun close() = db.close()

    @Test fun restoreRollsBackMalformedTracks() = runBlocking {
        val result = library.importBackupJson("""{"favorites":[
            {"sourceId":"s","trackId":"1","title":"one","artist":"a"},
            {"sourceId":"s","trackId":"","title":"bad","artist":"a"}]}""")
        assertTrue(result.isFailure)
        assertTrue(library.favorites.first().isEmpty())
    }

    @Test fun importedPlaylistUsesGeneratedIdAndPreservesOrder() = runBlocking {
        library.importBackupJson("""{"playlists":[{"id":"","name":"mix","tracks":[
            {"sourceId":"s","trackId":"1","title":"one","artist":"a"},
            {"sourceId":"s","trackId":"2","title":"two","artist":"a"}]}]}""").getOrThrow()
        val playlist = library.playlists.first().single()
        assertTrue(playlist.id.isNotEmpty())
        assertEquals(listOf("1", "2"), library.observeTracksInPlaylist(playlist.id).first().map { it.trackId })
    }

    @Test fun mergePreservesLocalDownloadAndRemainsIdempotent() = runBlocking {
        library.toggleFavorite(song)
        val playlist = library.createPlaylist("Mix")
        library.addTrackToPlaylist(playlist.id, song)
        library.saveDownloadRecord(song, "/private/audio.mp3", 42)
        val json = library.exportBackupJson()
        assertFalse(json.contains("/private/"))
        repeat(2) { library.importBackupJson(json).getOrThrow() }
        assertEquals(1, library.playlists.first().single().trackCount)
        assertEquals(42L, library.favorites.first().single().fileSizeBytes)
        library.deletePlaylist(playlist.id)
        assertTrue(library.observeTracksInPlaylist(playlist.id).first().isEmpty())
    }
}

@RunWith(AndroidJUnit4::class)
class NativePluginTest {
    @Test fun loadAndRunPluginWithoutNetwork() = runBlocking {
        val rule = QuickJsMusicSource.inspectScriptToRule("""
            module.exports = {
                id:'fixture', name:'fixture',
                async searchTracks(q) {
                    return [{trackId:'1', title:q, artist:teatime.getUserHeaders()}];
                },
                async resolveStream(t) { return {url:'https://example.org/'+t.trackId}; }
            };
        """.trimIndent())
        val source = QuickJsMusicSource(rule) { CookieGrant.create("example.org", "session=private") }
        val track = source.searchTracks("test \"quote\" 音乐").single()
        assertEquals("test \"quote\" 音乐", track.title)
        assertEquals("{}", track.artist)
        assertEquals("https://example.org/1", source.resolveStream(track).url)
        assertTrue(source.searchPlaylists("x").isEmpty())
    }

    @Test fun jsAwaitsHostHttpAndReportsRejection() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("fixture").body("offline fixture".toResponseBody()).build()
        }.build()
        val rule = QuickJsMusicSource.inspectScriptToRule("""
            globalThis.teatimePlugin = {
                id:'fixture', name:'fixture',
                async searchTracks(q) {
                    const data = JSON.parse(await teatime.httpGet('https://example.org/'));
                    if (q === 'bad') throw new Error('fixture failure');
                    return [{trackId:'1', title:data.body}];
                }
            };
        """.trimIndent())
        val source = QuickJsMusicSource(rule, client)
        assertEquals("offline fixture", source.searchTracks("x").single().title)
        val failure = runCatching { source.searchTracks("bad") }.exceptionOrNull()
        assertTrue(failure.toString(), failure?.message.orEmpty().contains("fixture failure"))
    }
}

@RunWith(AndroidJUnit4::class)
class LibraryMigrationTest {
    @Test fun upgradeFromVersionOnePreservesFavoritesAndPlaylistOrder() = upgrade(1)
    @Test fun upgradeFromVersionTwoPreservesDownloads() = upgrade(2)

    private fun upgrade(version: Int) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "migration-${java.util.UUID.randomUUID()}.db"
        try {
            context.openOrCreateDatabase(name, android.content.Context.MODE_PRIVATE, null).use { old ->
                old.execSQL("""CREATE TABLE tracks (
                    uid TEXT NOT NULL PRIMARY KEY, sourceId TEXT NOT NULL, trackId TEXT NOT NULL,
                    title TEXT NOT NULL, artist TEXT NOT NULL, album TEXT NOT NULL, coverUrl TEXT,
                    durationMs INTEGER NOT NULL, trimStartMs INTEGER NOT NULL, trimEndMs INTEGER NOT NULL,
                    extrasJson TEXT NOT NULL, isFavorite INTEGER NOT NULL, lastPlayedAt INTEGER NOT NULL)""")
                old.execSQL("""CREATE TABLE playlists (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL,
                    description TEXT NOT NULL, coverUrl TEXT, createdAt INTEGER NOT NULL)""")
                old.execSQL("""CREATE TABLE playlist_tracks (playlistId TEXT NOT NULL, trackUid TEXT NOT NULL,
                    addedAt INTEGER NOT NULL, PRIMARY KEY(playlistId,trackUid))""")
                old.execSQL("""CREATE TABLE source_rules (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL,
                    ruleJson TEXT NOT NULL, enabled INTEGER NOT NULL, updatedAt INTEGER NOT NULL)""")
                old.execSQL("INSERT INTO tracks VALUES ('s:1','s','1','A','B','',NULL,1000,10,0,'{}',1,123)")
                old.execSQL("INSERT INTO playlists VALUES ('p','mix','',NULL,1)")
                old.execSQL("INSERT INTO playlist_tracks VALUES ('p','s:1',1)")
                if (version == 2) {
                    old.execSQL("ALTER TABLE tracks ADD COLUMN localFilePath TEXT")
                    old.execSQL("ALTER TABLE tracks ADD COLUMN fileSizeBytes INTEGER NOT NULL DEFAULT 0")
                    old.execSQL("ALTER TABLE tracks ADD COLUMN downloadedAt INTEGER NOT NULL DEFAULT 0")
                    old.execSQL("UPDATE tracks SET localFilePath='/fixture', fileSizeBytes=42, downloadedAt=123")
                }
                old.version = version
            }
            val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3).build()
            try {
                val library = LibraryRepository(db)
                val saved = library.favorites.first().single()
                assertEquals("s:1", saved.uid)
                assertEquals(10L, saved.trimStartMs)
                assertEquals(saved, library.observeTracksInPlaylist("p").first().single())
                if (version == 1) assertTrue(library.downloadedTracks.first().isEmpty())
                else assertEquals(42L, library.downloadedTracks.first().single().fileSizeBytes)
                assertNull(db.lyricDao().timing(saved.uid))
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
