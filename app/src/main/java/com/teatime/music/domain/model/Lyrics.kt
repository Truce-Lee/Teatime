package com.teatime.music.domain.model

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset

const val MAX_LYRIC_BYTES = 512 * 1024

data class LyricLine(val timeMs: Long, val text: String)

data class LyricDocument(
    val lines: List<LyricLine> = emptyList(),
    val plain: List<String> = emptyList(),
    val instrumental: Boolean = false,
)

object LrcParser {
    private val stamp = Regex("""\[(\d{1,3}):([0-5]\d)(?:[.:](\d{1,3}))?]""")
    private val offset = Regex("""(?i)\[offset:\s*([+-]?\d{1,8})\s*]""")
    private val metadata = Regex("""(?i)\[(ar|al|ti|au|by|length|offset|re|ve):.*]""")

    fun parse(rawLrc: String?): List<LyricLine> = document(rawLrc)?.lines.orEmpty()

    fun document(raw: String?): LyricDocument? {
        if (raw.isNullOrBlank() || raw.length > MAX_LYRIC_BYTES || raw.toByteArray().size > MAX_LYRIC_BYTES) return null
        val text = raw.removePrefix("\uFEFF")
        val advance = offset.find(text)?.groupValues?.get(1)?.toLong() ?: 0L
        val synced = sortedMapOf<Long, MutableSet<String>>()
        val plain = mutableListOf<String>()
        var expanded = 0
        for (line in text.lineSequence().map { it.trim() }) {
            if (line.isEmpty() || metadata.matches(line)) continue
            val times = mutableListOf<Long>()
            var index = 0
            while (index < line.length) {
                val match = stamp.matchAt(line, index) ?: break
                val (minutes, seconds, fraction) = match.destructured
                times += (minutes.toLong() * 60 + seconds.toLong()) * 1000 + fraction.padEnd(3, '0').toLong() - advance
                index = match.range.last + 1
                while (index < line.length && line[index].isWhitespace()) index++
                if (times.size > 128) return null
            }
            val content = line.substring(index)
            if (content.isEmpty()) continue
            expanded += content.length * times.size.coerceAtLeast(1)
            if (expanded > MAX_LYRIC_BYTES * 2 || synced.size + plain.size >= 10000) return null
            if (times.isEmpty()) plain += content
            else times.forEach { synced.getOrPut(it) { linkedSetOf() }.add(content) }
        }
        return when {
            synced.isNotEmpty() -> LyricDocument(lines = synced.map { LyricLine(it.key, it.value.joinToString("\n")) })
            plain.isNotEmpty() -> LyricDocument(plain = plain)
            else -> null
        }
    }
}

object LyricFile {
    fun read(input: InputStream): String {
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            require(out.size() + n <= MAX_LYRIC_BYTES) { "歌词文件不能超过 512 KiB" }
            out.write(buffer, 0, n)
        }
        val bytes = out.toByteArray()
        fun decode(charset: Charset) = charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        val bom = bytes.take(2).map { it.toInt() and 255 }
        val text = when (bom) {
            listOf(255, 254), listOf(254, 255) -> decode(Charsets.UTF_16)
            else -> runCatching { decode(Charsets.UTF_8) }.getOrElse { decode(Charset.forName("GB18030")) }
        }.removePrefix("\uFEFF")
        require(text.none { it.isISOControl() && !it.isWhitespace() }) { "请选择文本歌词文件" }
        return text
    }
}

/** Playback time is clip-relative. The LRC header offset has already been applied by the parser. */
data class LyricTimeline(val trimStartMs: Long, val offsetMs: Long, val clipRelative: Boolean) {
    private val shift = (if (clipRelative) 0L else trimStartMs) + offsetMs

    fun active(lines: List<LyricLine>, progressMs: Long): Int {
        val index = lines.binarySearchBy(progressMs + shift) { it.timeMs }
        return if (index >= 0) index else -index - 2
    }

    fun seek(timeMs: Long, durationMs: Long): Long =
        (timeMs - shift).coerceIn(0L, durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE)
}
