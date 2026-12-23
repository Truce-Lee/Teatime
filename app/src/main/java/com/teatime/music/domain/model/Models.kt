package com.teatime.music.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class Track(
    val sourceId: String,
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val coverUrl: String? = null,
    val durationMs: Long = 0L,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val localFilePath: String? = null,
    val fileSizeBytes: Long = 0L,
    val extras: Map<String, String> = emptyMap(),
) {
    val uid: String get() = "$sourceId:$trackId"
}

@Serializable
data class Playlist(
    val id: String,
    val name: String,
    val description: String = "",
    val coverUrl: String? = null,
    val sourceId: String = "local",
    val trackCount: Int = 0,
    val isLocal: Boolean = true,
)

@Serializable
data class AudioStream(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val mimeType: String? = null,
    val bitrateKbps: Int? = null,
    val expiresAtMs: Long? = null,
)

enum class SearchCategory(val label: String) {
    TRACKS("单曲"),
    PLAYLISTS("合集 / 歌单"),
    CREATORS("创作者"),
}

enum class PlayRepeatMode(val label: String) {
    LIST_LOOP("列表循环"),
    SINGLE_LOOP("单曲循环"),
    SHUFFLE("随机播放"),
}

data class LyricLine(
    val timeMs: Long,
    val text: String,
)

object LrcParser {
    private val lineRegex = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?](.*)""")

    fun parse(rawLrc: String?): List<LyricLine> {
        if (rawLrc.isNullOrBlank()) return emptyList()
        return rawLrc.lineSequence()
            .mapNotNull { line ->
                val match = lineRegex.matchEntire(line.trim()) ?: return@mapNotNull null
                val min = match.groupValues[1].toLongOrNull() ?: 0L
                val sec = match.groupValues[2].toLongOrNull() ?: 0L
                val fracRaw = match.groupValues[3]
                val millis = when (fracRaw.length) {
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10
                    3 -> fracRaw.toLongOrNull() ?: 0L
                    else -> 0L
                }
                val text = match.groupValues[4].trim()
                if (text.isEmpty()) return@mapNotNull null
                LyricLine(timeMs = (min * 60 + sec) * 1000 + millis, text = text)
            }
            .sortedBy { it.timeMs }
            .toList()
    }
}
