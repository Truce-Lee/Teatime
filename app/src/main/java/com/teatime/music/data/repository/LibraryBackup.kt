package com.teatime.music.data.repository

import com.teatime.music.data.network.HttpClientProvider
import com.teatime.music.domain.model.Track
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.UUID

/** Deliberately not Track: legacy file paths, size, and unknown fields never enter Room. */
@Serializable
internal data class BackupTrack(
    val sourceId: String,
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val coverUrl: String? = null,
    val durationMs: Long = 0L,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val extras: Map<String, String> = emptyMap(),
) {
    fun restore(): Track {
        require(sourceId.isNotBlank() && trackId.isNotBlank()) { "曲目标识不能为空" }
        require(durationMs >= 0 && trimStartMs >= 0 && (trimEndMs == 0L || trimEndMs > trimStartMs)) { "歌曲时间无效" }
        return Track(sourceId, trackId, title, artist, album, coverUrl?.webUrl(), durationMs,
            trimStartMs, trimEndMs, extras = portableExtras(sourceId, extras))
    }
}

private fun String.webUrl() = toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }?.toString()

private fun portableExtras(sourceId: String, extras: Map<String, String>): Map<String, String> = buildMap {
    for ((key, value) in extras) {
        when (key) {
            "audioUrl", "pageUrl" -> value.webUrl()?.let { put(key, it) }
            "streamUrl" -> if (sourceId == "radio_browser") value.webUrl()?.let { put(key, it) }
            "cid", "id", "page", "isLive", "bitrate", "mimeType" -> put(key, value)
        }
    }
}

internal fun Track.backup() = BackupTrack(sourceId, trackId, title, artist, album, coverUrl?.webUrl(),
    durationMs, trimStartMs, trimEndMs, portableExtras(sourceId, extras))

@Serializable
internal data class PlaylistBackupItem(
    val id: String = "",
    val name: String,
    val description: String = "",
    val tracks: List<BackupTrack> = emptyList(),
)

@Serializable
internal data class LibraryBackup(
    val version: Int = 1,
    val favorites: List<BackupTrack> = emptyList(),
    val playlists: List<PlaylistBackupItem> = emptyList(),
) {
    fun encode(): String = HttpClientProvider.json.encodeToString(this)

    companion object {
        fun decode(text: String): LibraryBackup {
            val backup = HttpClientProvider.json.decodeFromString<LibraryBackup>(text)
            require(backup.version == 1) { "不支持的备份版本：${backup.version}" }
            return backup.copy(playlists = backup.playlists.map { pl ->
                pl.copy(id = pl.id.ifBlank { "pl_${UUID.randomUUID()}" }, name = pl.name.ifBlank { "导入歌单" })
            })
        }
    }
}
