package com.teatime.music

import com.teatime.music.data.download.OfflineFiles
import com.teatime.music.data.download.copyLimited
import com.teatime.music.domain.model.AudioStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream

class OfflineFilesTest {
    @get:Rule val temp = TemporaryFolder()
    private val track = song("a")
    private val stream = AudioStream("https://example.org/a.mp3?signature=test")
    @Test fun filenameIsStable() {
        val files = OfflineFiles(temp.root)
        assertEquals(files.destination(track, stream), files.destination(track, stream.copy(url = "https://other.org/a.mp3")))
    }
    @Test fun onlyOwnedFileForSameTrackIsAccepted() {
        val files = OfflineFiles(temp.root)
        val file = files.destination(track, stream)
        files.publish(file) { it.writeText("ok") }
        assertEquals(file, files.existing(track.copy(localFilePath = file.path)))
        assertNull(files.existing(song("b").copy(localFilePath = file.path)))
    }
    @Test fun pathOutsideDirectoryRejectedEvenWithRightName() {
        val files = OfflineFiles(temp.root)
        val file = temp.newFile(files.destination(track, stream).name).apply { writeText("data") }
        assertNull(files.existing(track.copy(localFilePath = file.path)))
    }
    @Test fun failedWriteKeepsLastGoodCopyAndNoPartialFiles() {
        val files = OfflineFiles(temp.root)
        val file = files.destination(track, stream)
        files.publish(file) { it.writeText("good") }
        assertThrows(IllegalStateException::class.java) {
            files.publish(file) { it.writeText("incomplete"); error("interrupted") }
        }
        assertEquals("good", file.readText())
        assertEquals(1, files.directory.listFiles()!!.size)
    }
    @Test fun atomicRefresh() {
        val files = OfflineFiles(temp.root)
        val file = files.destination(track, stream)
        files.publish(file) { it.writeText("old") }
        files.publish(file) { it.writeText("new") }
        assertEquals("new", file.readText())
    }
    @Test fun unknownLengthBounded() {
        assertThrows(IllegalStateException::class.java) { copyLimited("1234".byteInputStream(), ByteArrayOutputStream(), -1, 3) }
    }
    @Test fun knownLengthBoundedBeforeReading() {
        assertThrows(IllegalArgumentException::class.java) { copyLimited("".byteInputStream(), ByteArrayOutputStream(), 50, 3) }
    }
    @Test fun truncatedDownloadRejected() {
        assertThrows(IllegalStateException::class.java) { copyLimited("abc".byteInputStream(), ByteArrayOutputStream(), 4) }
    }
    @Test fun emptyDownloadRejected() {
        assertThrows(IllegalStateException::class.java) { copyLimited("".byteInputStream(), ByteArrayOutputStream(), -1) }
    }
    @Test fun exactLimitAccepted() {
        val output = ByteArrayOutputStream()
        copyLimited("abc".byteInputStream(), output, -1, 3)
        assertEquals("abc", output.toString())
    }
    @Test fun hlsWithQuery() = assertTrue(AudioStream("https://example.org/LIVE.M3U8?abc").isAdaptive)
    @Test fun dashWithFragment() = assertTrue(AudioStream("https://example.org/play.mpd#x").isAdaptive)
    @Test fun mimeOnlyHls() = assertTrue(stream.copy(mimeType = "application/vnd.apple.mpegurl").isAdaptive)
    @Test fun progressiveWithQuery() = assertFalse(stream.isAdaptive)
}
