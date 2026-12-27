package com.teatime.music.data.download

import com.teatime.music.domain.model.AudioStream
import com.teatime.music.domain.model.Track
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Rebuild file names locally; Room paths are hints, never authority to delete a file. */
internal class OfflineFiles(filesDir: File) {
    val directory = File(filesDir, "offline_downloads")

    fun destination(track: Track, stream: AudioStream): File {
        val path = stream.url.substringBefore('?').lowercase()
        val mime = stream.mimeType.orEmpty().lowercase()
        val ext = when {
            "flac" in mime || path.endsWith(".flac") -> "flac"
            "mpeg" in mime || path.endsWith(".mp3") -> "mp3"
            "ogg" in mime || path.endsWith(".ogg") -> "ogg"
            "wav" in mime || path.endsWith(".wav") -> "wav"
            path.endsWith(".m4s") || path.endsWith(".m4a") || "mp4" in mime -> "m4a"
            else -> "audio"
        }
        return File(directory, "${fileId(track)}.$ext")
    }

    fun existing(track: Track): File? {
        val file = track.localFilePath?.let(::File) ?: return null
        if (file.parentFile != directory || file.nameWithoutExtension != fileId(track)) return null
        if (file.extension !in setOf("flac", "mp3", "ogg", "wav", "m4a", "audio")) return null
        return file.takeIf { !Files.isSymbolicLink(it.toPath()) && it.isFile && it.length() > 0 }
    }

    fun publish(target: File, write: (File) -> Unit) {
        check(directory.mkdirs() || directory.isDirectory) { "无法创建下载目录" }
        val temp = File.createTempFile("audio-", ".part", directory)
        try {
            write(temp)
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    // Preserve file identities used in previous releases.
    private fun fileId(track: Track) = MessageDigest.getInstance("SHA-1").digest(track.uid.toByteArray())
        .take(10).joinToString("") { "%02x".format(it) }
}

internal fun copyLimited(
    input: InputStream, output: OutputStream, expected: Long,
    limit: Long = 512L * 1024 * 1024, progress: (Long) -> Unit = {},
) {
    require(expected <= limit) { "文件超过下载大小限制" }
    val buffer = ByteArray(16 * 1024)
    var size = 0L
    while (true) {
        val count = input.read(buffer)
        if (count == -1) break
        size += count
        check(size <= limit) { "文件超过下载大小限制" }
        progress(size)
        output.write(buffer, 0, count)
    }
    check(size > 0 && (expected < 0 || size == expected)) { "下载内容为空或不完整" }
}
