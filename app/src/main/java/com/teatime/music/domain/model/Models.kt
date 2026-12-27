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
    val isLive: Boolean get() = sourceId == "radio_browser" || extras["isLive"].toBoolean()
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
) {
    val isAdaptive: Boolean get() {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        val type = mimeType.orEmpty().lowercase()
        return path.endsWith(".m3u8") || path.endsWith(".mpd") || "mpegurl" in type || "dash+xml" in type
    }
}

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
