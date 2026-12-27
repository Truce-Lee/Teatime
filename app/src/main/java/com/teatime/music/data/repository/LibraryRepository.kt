package com.teatime.music.data.repository

import androidx.room.withTransaction
import com.teatime.music.attempt
import com.teatime.music.data.local.AppDatabase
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
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

class LibraryRepository(private val database: AppDatabase) {
    private val dao = database.libraryDao()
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

    suspend fun toggleFavorite(track: Track): Boolean = database.withTransaction {
        val existing = dao.getTrackByUid(track.uid)
        val nextFav = !(existing?.isFavorite ?: false)
        if (existing == null) {
            dao.upsertTrack(track.toEntity(isFavorite = nextFav))
        } else {
            dao.updateFavorite(track.uid, nextFav)
        }
        nextFav
    }

    suspend fun recordPlayed(track: Track) = database.withTransaction {
        val now = System.currentTimeMillis()
        val existing = dao.getTrackByUid(track.uid)
        if (existing == null) {
            dao.upsertTrack(track.toEntity(lastPlayedAt = now))
        } else {
            dao.updateLastPlayed(track.uid, now)
        }
    }

    suspend fun updateTrim(track: Track, startMs: Long, endMs: Long) = database.withTransaction {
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

    suspend fun deletePlaylist(playlistId: String) = database.withTransaction {
        dao.clearPlaylistTracks(playlistId)
        dao.deletePlaylist(playlistId)
    }

    suspend fun addTrackToPlaylist(playlistId: String, track: Track) = database.withTransaction {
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

    suspend fun saveDownloadRecord(track: Track, localFilePath: String, fileSizeBytes: Long) = database.withTransaction {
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

    suspend fun exportBackupJson(): String = withContext(Dispatchers.Default) {
        database.withTransaction {
            val favs = dao.getFavoritesOnce().map { it.toDomain().backup() }
            val playlists = dao.getAllPlaylistsOnce().map { pl ->
                val tracks = dao.getTracksInPlaylistOnce(pl.id).map { it.toDomain().backup() }
                PlaylistBackupItem(pl.id, pl.name, pl.description, tracks)
            }
            LibraryBackup(favorites = favs, playlists = playlists)
        }.encode()
    }

    suspend fun importBackupJson(rawJson: String): Result<String> = attempt {
        val backup = withContext(Dispatchers.Default) { LibraryBackup.decode(rawJson) }
        database.withTransaction {
            backup.favorites.forEach { item ->
                val track = item.restore()
                if (dao.getTrackByUid(track.uid) == null) dao.upsertTrack(track.toEntity(isFavorite = true))
                else dao.updateFavorite(track.uid, true)
            }
            val now = System.currentTimeMillis()
            backup.playlists.forEach { pl ->
                dao.upsertPlaylist(PlaylistEntity(id = pl.id, name = pl.name, description = pl.description))
                pl.tracks.forEachIndexed { index, item ->
                    val track = item.restore()
                    if (dao.getTrackByUid(track.uid) == null) dao.upsertTrack(track.toEntity())
                    dao.addTrackToPlaylist(PlaylistTrackCrossRef(pl.id, track.uid, addedAt = now - index))
                }
            }
        }
        "已导入 ${backup.favorites.size} 首收藏与 ${backup.playlists.size} 个歌单"
    }
}
