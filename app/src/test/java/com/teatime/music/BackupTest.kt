package com.teatime.music

import com.teatime.music.data.repository.LibraryBackup
import com.teatime.music.data.repository.PlaylistBackupItem
import com.teatime.music.data.repository.backup
import com.teatime.music.domain.model.LrcParser
import org.junit.Assert.*
import org.junit.Test

class BackupTest {
    private val original = song("x").copy(trimStartMs = 50, trimEndMs = 2000)
    @Test fun trackRoundTrip() {
        val text = LibraryBackup(favorites = listOf(original.backup())).encode()
        assertEquals(original, LibraryBackup.decode(text).favorites.single().restore())
    }
    @Test fun oldBackupPathsIgnored() {
        val data = """{"favorites":[{"sourceId":"a","trackId":"b","title":"t","artist":"a","localFilePath":"/example","fileSizeBytes":42}]}"""
        val track = LibraryBackup.decode(data).favorites.single().restore()
        assertNull(track.localFilePath)
        assertEquals(0L, track.fileSizeBytes)
    }
    @Test fun exportDoesNotContainPrivateState() {
        val local = original.copy(localFilePath = "/private", fileSizeBytes = 200,
            extras = mapOf("Cookie" to "sensitive", "contentUri" to "content://audio/2", "cid" to "42"))
        val data = LibraryBackup(favorites = listOf(local.backup())).encode()
        listOf("/private", "fileSizeBytes", "sensitive", "content://").forEach { assertFalse(data.contains(it)) }
        assertEquals(mapOf("cid" to "42"), LibraryBackup.decode(data).favorites.single().restore().extras)
    }
    @Test fun rssAndHtmlLinksPreserved() {
        val links = mapOf("audioUrl" to "https://example.org/audio.mp3", "pageUrl" to "https://example.org/song")
        assertEquals(links, original.copy(extras = links).backup().restore().extras)
    }
    @Test fun localUriNotPortable() {
        assertNull(original.copy(coverUrl = "file:///local").backup().restore().coverUrl)
    }
    @Test fun unsupportedVersionRejected() {
        assertThrows(IllegalArgumentException::class.java) { LibraryBackup.decode("""{"version":99}""") }
    }
    @Test fun invalidClipRejected() {
        assertThrows(IllegalArgumentException::class.java) { original.copy(trimEndMs = 10).backup().restore() }
    }
    @Test fun emptyPlaylistIdsAssignedOnce() {
        val item = PlaylistBackupItem("", "", tracks = listOf(original.backup()))
        val lists = LibraryBackup.decode(LibraryBackup(playlists = listOf(item, item)).encode()).playlists
        assertTrue(lists.all { it.id.isNotBlank() && it.name.isNotBlank() })
        assertNotEquals(lists.first().id, lists.last().id)
    }
    @Test fun existingPlaylistIdPreserved() {
        val list = PlaylistBackupItem("stable", "list")
        assertEquals(list, LibraryBackup.decode(LibraryBackup(playlists = listOf(list)).encode()).playlists.single())
    }
}

class LyricsTest {
    @Test fun blankLyrics() = assertTrue(LrcParser.parse(null).isEmpty())
    @Test fun ignoreMetadata() = assertTrue(LrcParser.parse("[ar:singer]\n[00:00] ").isEmpty())
    @Test fun secondsOnly() = assertEquals(61000L, LrcParser.parse("[01:01]a").single().timeMs)
    @Test fun tenths() = assertEquals(100L, LrcParser.parse("[00:00.1]a").single().timeMs)
    @Test fun hundredths() = assertEquals(120L, LrcParser.parse("[00:00.12]a").single().timeMs)
    @Test fun milliseconds() = assertEquals(123L, LrcParser.parse("[00:00.123]a").single().timeMs)
    @Test fun sortByTime() = assertEquals(listOf("x", "y"), LrcParser.parse("[00:03]y\n[00:01]x").map { it.text })
}
