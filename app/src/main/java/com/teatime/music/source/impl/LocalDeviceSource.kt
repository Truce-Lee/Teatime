package com.teatime.music.source.impl

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.teatime.music.domain.model.AudioStream
import com.teatime.music.domain.model.Playlist
import com.teatime.music.domain.model.Track
import com.teatime.music.source.MusicSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 本地设备音乐源：
 * 通过 Android MediaStore 扫描本机音频文件（MP3 / FLAC / M4A / OGG / WAV），
 * 无网络即可直接播放，与在线规则源无缝统一管理。
 */
class LocalDeviceSource(
    private val context: Context,
) : MusicSource {

    companion object {
        const val SOURCE_ID = "local_device"
        const val ALL_LOCAL_PLAYLIST_ID = "local_all_audio"

        fun requiredAudioPermission(): String =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.READ_MEDIA_AUDIO
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }

        fun hasAudioPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, requiredAudioPermission()) ==
                PackageManager.PERMISSION_GRANTED
    }

    override val id: String = SOURCE_ID
    override val displayName: String = "本地音乐"
    override val description: String = "扫描本机存储的音频文件（MP3 / FLAC / M4A / WAV）"

    suspend fun scanAllLocalTracks(): List<Track> = withContext(Dispatchers.IO) {
        if (!hasAudioPermission(context)) return@withContext emptyList()

        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.MIME_TYPE,
        )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= 10000"
        val sortOrder = "${MediaStore.Audio.Media.DATE_ADDED} DESC"

        val results = mutableListOf<Track>()
        val albumArtBase = "content://media/external/audio/albumart".toUri()

        runCatching {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                null,
                sortOrder,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)

                while (cursor.moveToNext()) {
                    val mediaId = cursor.getLong(idCol)
                    val contentUri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        mediaId,
                    )
                    val title = cursor.getString(titleCol).orEmpty().ifBlank { "未知曲目" }
                    val rawArtist = cursor.getString(artistCol).orEmpty()
                    val artist = if (rawArtist.isBlank() || rawArtist == "<unknown>") "未知艺术家" else rawArtist
                    val rawAlbum = cursor.getString(albumCol).orEmpty()
                    val album = if (rawAlbum == "<unknown>") "" else rawAlbum
                    val albumId = cursor.getLong(albumIdCol)
                    val duration = cursor.getLong(durationCol)
                    val mime = cursor.getString(mimeCol).orEmpty()

                    val coverUri = if (albumId > 0L) {
                        ContentUris.withAppendedId(albumArtBase, albumId).toString()
                    } else {
                        null
                    }

                    results += Track(
                        sourceId = SOURCE_ID,
                        trackId = mediaId.toString(),
                        title = title,
                        artist = artist,
                        album = album,
                        coverUrl = coverUri,
                        durationMs = duration,
                        extras = mapOf(
                            "contentUri" to contentUri.toString(),
                            "mimeType" to mime,
                        ),
                    )
                }
            }
        }
        results
    }

    override suspend fun searchTracks(query: String, page: Int): List<Track> {
        if (page > 1) return emptyList()
        val all = scanAllLocalTracks()
        if (query.isBlank()) return all
        val q = query.trim().lowercase()
        return all.filter {
            it.title.lowercase().contains(q) ||
                it.artist.lowercase().contains(q) ||
                it.album.lowercase().contains(q)
        }
    }

    override suspend fun searchPlaylists(query: String, page: Int): List<Playlist> {
        if (page > 1) return emptyList()
        val count = scanAllLocalTracks().size
        if (count == 0) return emptyList()
        return listOf(
            Playlist(
                id = ALL_LOCAL_PLAYLIST_ID,
                name = "本机全部音乐",
                description = "扫描自设备本地音频库",
                sourceId = SOURCE_ID,
                trackCount = count,
                isLocal = true,
            )
        )
    }

    override suspend fun getPlaylistTracks(playlistId: String): List<Track> = scanAllLocalTracks()

    override suspend fun resolveStream(track: Track): AudioStream {
        val uri = track.extras["contentUri"]
            ?: ContentUris.withAppendedId(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                track.trackId.toLong(),
            ).toString()
        return AudioStream(
            url = uri,
            mimeType = track.extras["mimeType"]?.ifBlank { null },
        )
    }
}
