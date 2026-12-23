package com.teatime.music.data.repository

import com.teatime.music.data.local.LibraryDao
import com.teatime.music.data.local.PlaylistEntity
import com.teatime.music.data.local.PlaylistTrackCrossRef
import com.teatime.music.data.local.SourceRuleEntity
import com.teatime.music.data.local.toDomain
import com.teatime.music.data.local.toEntity
import com.teatime.music.data.network.HttpClientProvider
import com.teatime.music.domain.model.Playlist
import com.teatime.music.domain.model.Track
import com.teatime.music.source.engine.SourceRule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.util.UUID

@Serializable
data class PlaylistBackupItem(
    val id: String,
    val name: String,
    val description: String = "",
    val tracks: List<Track> = emptyList(),
)

@Serializable
data class LibraryBackup(
    val version: Int = 1,
    val favorites: List<Track> = emptyList(),
    val playlists: List<PlaylistBackupItem> = emptyList(),
)

class LibraryRepository(
    private val dao: LibraryDao,
) {
    val favorites: Flow<List<Track>> = dao.observeFavorites().map { list -> list.map { it.toDomain() } }

    val recentPlayed: Flow<List<Track>> = dao.observeRecentPlayed().map { list -> list.map { it.toDomain() } }

    val downloadedTracks: Flow<List<Track>> = dao.observeDownloadedTracks().map { list -> list.map { it.toDomain() } }

    val playlists: Flow<List<Playlist>> = dao.observePlaylistsWithCount().map { list ->
        list.map { row ->
            Playlist(
                id = row.id,
                name = row.name,
                description = row.description,
                coverUrl = row.coverUrl,
                sourceId = "local",
                trackCount = row.trackCount,
                isLocal = true,
            )
        }
    }

    val savedRules: Flow<List<SourceRule>> = dao.observeSourceRules().map { entities ->
        entities.mapNotNull { entity ->
            runCatching { HttpClientProvider.json.decodeFromString<SourceRule>(entity.ruleJson) }.getOrNull()
        }
    }

    fun observeTracksInPlaylist(playlistId: String): Flow<List<Track>> =
        dao.observeTracksInPlaylist(playlistId).map { list -> list.map { it.toDomain() } }

    suspend fun getSavedTrackOrOriginal(track: Track): Track {
        val existing = dao.getTrackByUid(track.uid)
        return existing?.toDomain() ?: track
    }

    suspend fun toggleFavorite(track: Track): Boolean {
        val existing = dao.getTrackByUid(track.uid)
        val nextFav = !(existing?.isFavorite ?: false)
        if (existing == null) {
            dao.upsertTrack(track.toEntity(isFavorite = nextFav))
        } else {
            dao.updateFavorite(track.uid, nextFav)
        }
        return nextFav
    }

    suspend fun recordPlayed(track: Track) {
        val now = System.currentTimeMillis()
        val existing = dao.getTrackByUid(track.uid)
        if (existing == null) {
            dao.upsertTrack(track.toEntity(lastPlayedAt = now))
        } else {
            dao.updateLastPlayed(track.uid, now)
        }
    }

    suspend fun updateTrim(track: Track, startMs: Long, endMs: Long) {
        val existing = dao.getTrackByUid(track.uid)
        if (existing == null) {
            dao.upsertTrack(
                track.copy(trimStartMs = startMs, trimEndMs = endMs).toEntity()
            )
        } else {
            dao.updateTrim(track.uid, startMs, endMs)
        }
    }

    suspend fun createPlaylist(name: String, description: String = ""): Playlist {
        val id = "pl_${UUID.randomUUID().toString().take(8)}"
        val entity = PlaylistEntity(id = id, name = name.trim(), description = description.trim())
        dao.upsertPlaylist(entity)
        return Playlist(id = id, name = entity.name, description = entity.description, isLocal = true)
    }

    suspend fun renamePlaylist(playlistId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isNotEmpty()) {
            dao.renamePlaylist(playlistId, trimmed)
        }
    }

    suspend fun deletePlaylist(playlistId: String) {
        dao.clearPlaylistTracks(playlistId)
        dao.deletePlaylist(playlistId)
    }

    suspend fun addTrackToPlaylist(playlistId: String, track: Track) {
        val existing = dao.getTrackByUid(track.uid)
        if (existing == null) {
            dao.upsertTrack(track.toEntity())
        }
        dao.addTrackToPlaylist(PlaylistTrackCrossRef(playlistId = playlistId, trackUid = track.uid))
    }

    suspend fun removeTrackFromPlaylist(playlistId: String, trackUid: String) {
        dao.removeTrackFromPlaylist(playlistId, trackUid)
    }

    suspend fun saveRule(rule: SourceRule) {
        dao.upsertSourceRule(
            SourceRuleEntity(
                id = rule.id,
                name = rule.name,
                ruleJson = HttpClientProvider.json.encodeToString(rule),
            )
        )
    }

    suspend fun deleteRule(ruleId: String) {
        dao.deleteSourceRule(ruleId)
    }

    suspend fun saveDownloadRecord(track: Track, localFilePath: String, fileSizeBytes: Long) {
        val now = System.currentTimeMillis()
        val existing = dao.getTrackByUid(track.uid)
        if (existing == null) {
            dao.upsertTrack(
                track.toEntity(
                    localFilePath = localFilePath,
                    fileSizeBytes = fileSizeBytes,
                    downloadedAt = now,
                )
            )
        } else {
            dao.updateDownloadInfo(track.uid, localFilePath, fileSizeBytes, now)
        }
    }

    suspend fun clearDownloadRecord(trackUid: String) {
        dao.updateDownloadInfo(trackUid, null, 0L, 0L)
    }

    suspend fun getAllDownloadedTracksOnce(): List<Track> =
        dao.getDownloadedTracksOnce().map { it.toDomain() }

    suspend fun clearAllDownloadRecords() {
        dao.clearAllDownloadInfo()
    }

    /** 导出收藏与所有自建歌单为可读 JSON，方便备份与迁移 */
    suspend fun exportBackupJson(): String {
        val favs = dao.getFavoritesOnce().map { it.toDomain() }
        val pls = dao.getAllPlaylistsOnce().map { pl ->
            val tracks = dao.getTracksInPlaylistOnce(pl.id).map { it.toDomain() }
            PlaylistBackupItem(
                id = pl.id,
                name = pl.name,
                description = pl.description,
                tracks = tracks,
            )
        }
        return HttpClientProvider.json.encodeToString(
            LibraryBackup(favorites = favs, playlists = pls)
        )
    }

    /** 从备份 JSON 恢复收藏与歌单（幂等合并） */
    suspend fun importBackupJson(rawJson: String): Result<String> = runCatching {
        val backup = HttpClientProvider.json.decodeFromString<LibraryBackup>(rawJson)
        backup.favorites.forEach { track ->
            val existing = dao.getTrackByUid(track.uid)
            if (existing == null) {
                dao.upsertTrack(track.toEntity(isFavorite = true))
            } else {
                dao.updateFavorite(track.uid, true)
            }
        }
        backup.playlists.forEach { pl ->
            dao.upsertPlaylist(
                PlaylistEntity(
                    id = pl.id.ifBlank { "pl_${UUID.randomUUID().toString().take(8)}" },
                    name = pl.name.ifBlank { "导入歌单" },
                    description = pl.description,
                )
            )
            pl.tracks.forEach { track ->
                if (dao.getTrackByUid(track.uid) == null) {
                    dao.upsertTrack(track.toEntity())
                }
                dao.addTrackToPlaylist(
                    PlaylistTrackCrossRef(playlistId = pl.id, trackUid = track.uid)
                )
            }
        }
        "已导入 ${backup.favorites.size} 首收藏与 ${backup.playlists.size} 个歌单"
    }
}
