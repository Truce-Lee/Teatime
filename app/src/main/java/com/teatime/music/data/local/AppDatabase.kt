package com.teatime.music.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.teatime.music.data.network.HttpClientProvider
import com.teatime.music.domain.model.Playlist
import com.teatime.music.domain.model.Track
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.encodeToString

@Entity(tableName = "tracks")
data class TrackEntity(
    @PrimaryKey val uid: String,
    val sourceId: String,
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String,
    val coverUrl: String?,
    val durationMs: Long,
    val trimStartMs: Long,
    val trimEndMs: Long,
    val extrasJson: String,
    val isFavorite: Boolean = false,
    val lastPlayedAt: Long = 0L,
    val localFilePath: String? = null,
    val fileSizeBytes: Long = 0L,
    val downloadedAt: Long = 0L,
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String = "",
    val coverUrl: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "playlist_tracks",
    primaryKeys = ["playlistId", "trackUid"],
)
data class PlaylistTrackCrossRef(
    val playlistId: String,
    val trackUid: String,
    val addedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "source_rules")
data class SourceRuleEntity(
    @PrimaryKey val id: String,
    val name: String,
    val ruleJson: String,
    val enabled: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis(),
)

fun TrackEntity.toDomain(): Track = Track(
    sourceId = sourceId,
    trackId = trackId,
    title = title,
    artist = artist,
    album = album,
    coverUrl = coverUrl,
    durationMs = durationMs,
    trimStartMs = trimStartMs,
    trimEndMs = trimEndMs,
    localFilePath = localFilePath,
    fileSizeBytes = fileSizeBytes,
    extras = runCatching {
        HttpClientProvider.json.decodeFromString<Map<String, String>>(extrasJson)
    }.getOrDefault(emptyMap()),
)

fun Track.toEntity(
    isFavorite: Boolean = false,
    lastPlayedAt: Long = 0L,
    localFilePath: String? = this.localFilePath,
    fileSizeBytes: Long = this.fileSizeBytes,
    downloadedAt: Long = 0L,
): TrackEntity = TrackEntity(
    uid = uid,
    sourceId = sourceId,
    trackId = trackId,
    title = title,
    artist = artist,
    album = album,
    coverUrl = coverUrl,
    durationMs = durationMs,
    trimStartMs = trimStartMs,
    trimEndMs = trimEndMs,
    extrasJson = HttpClientProvider.json.encodeToString(extras),
    isFavorite = isFavorite,
    lastPlayedAt = lastPlayedAt,
    localFilePath = localFilePath,
    fileSizeBytes = fileSizeBytes,
    downloadedAt = downloadedAt,
)

data class PlaylistWithCountRow(
    val id: String,
    val name: String,
    val description: String,
    val coverUrl: String?,
    val createdAt: Long,
    val trackCount: Int,
)

@Dao
interface LibraryDao {
    @Query("SELECT * FROM tracks WHERE isFavorite = 1 ORDER BY lastPlayedAt DESC, title ASC")
    fun observeFavorites(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE lastPlayedAt > 0 ORDER BY lastPlayedAt DESC LIMIT 50")
    fun observeRecentPlayed(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE localFilePath IS NOT NULL ORDER BY downloadedAt DESC")
    fun observeDownloadedTracks(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE localFilePath IS NOT NULL")
    suspend fun getDownloadedTracksOnce(): List<TrackEntity>

    @Query(
        """
        UPDATE tracks
        SET localFilePath = :localFilePath, fileSizeBytes = :fileSizeBytes, downloadedAt = :downloadedAt
        WHERE uid = :uid
        """
    )
    suspend fun updateDownloadInfo(
        uid: String,
        localFilePath: String?,
        fileSizeBytes: Long,
        downloadedAt: Long,
    )

    @Query("UPDATE tracks SET localFilePath = NULL, fileSizeBytes = 0, downloadedAt = 0")
    suspend fun clearAllDownloadInfo()

    @Query("SELECT * FROM tracks WHERE uid = :uid LIMIT 1")
    suspend fun getTrackByUid(uid: String): TrackEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrack(track: TrackEntity)

    @Query("UPDATE tracks SET isFavorite = :favorite WHERE uid = :uid")
    suspend fun updateFavorite(uid: String, favorite: Boolean)

    @Query("UPDATE tracks SET trimStartMs = :startMs, trimEndMs = :endMs WHERE uid = :uid")
    suspend fun updateTrim(uid: String, startMs: Long, endMs: Long)

    @Query("UPDATE tracks SET lastPlayedAt = :timestamp WHERE uid = :uid")
    suspend fun updateLastPlayed(uid: String, timestamp: Long)

    @Query(
        """
        SELECT p.id, p.name, p.description, p.coverUrl, p.createdAt,
               COUNT(pt.trackUid) AS trackCount
        FROM playlists p
        LEFT JOIN playlist_tracks pt ON p.id = pt.playlistId
        GROUP BY p.id
        ORDER BY p.createdAt DESC
        """
    )
    fun observePlaylistsWithCount(): Flow<List<PlaylistWithCountRow>>

    @Query("SELECT * FROM playlists ORDER BY createdAt DESC")
    suspend fun getAllPlaylistsOnce(): List<PlaylistEntity>

    @Query("SELECT * FROM tracks WHERE isFavorite = 1")
    suspend fun getFavoritesOnce(): List<TrackEntity>

    @Query(
        """
        SELECT t.* FROM tracks t
        INNER JOIN playlist_tracks pt ON t.uid = pt.trackUid
        WHERE pt.playlistId = :playlistId
        ORDER BY pt.addedAt DESC
        """
    )
    suspend fun getTracksInPlaylistOnce(playlistId: String): List<TrackEntity>

    @Query("UPDATE playlists SET name = :newName WHERE id = :playlistId")
    suspend fun renamePlaylist(playlistId: String, newName: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylist(playlist: PlaylistEntity)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: String)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun clearPlaylistTracks(playlistId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addTrackToPlaylist(ref: PlaylistTrackCrossRef)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId AND trackUid = :trackUid")
    suspend fun removeTrackFromPlaylist(playlistId: String, trackUid: String)

    @Query(
        """
        SELECT t.* FROM tracks t
        INNER JOIN playlist_tracks pt ON t.uid = pt.trackUid
        WHERE pt.playlistId = :playlistId
        ORDER BY pt.addedAt DESC
        """
    )
    fun observeTracksInPlaylist(playlistId: String): Flow<List<TrackEntity>>

    @Query("SELECT COUNT(*) FROM playlist_tracks WHERE playlistId = :playlistId")
    fun observePlaylistTrackCount(playlistId: String): Flow<Int>

    @Query("SELECT * FROM source_rules ORDER BY updatedAt DESC")
    fun observeSourceRules(): Flow<List<SourceRuleEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSourceRule(rule: SourceRuleEntity)

    @Query("DELETE FROM source_rules WHERE id = :ruleId")
    suspend fun deleteSourceRule(ruleId: String)
}

@Database(
    entities = [
        TrackEntity::class,
        PlaylistEntity::class,
        PlaylistTrackCrossRef::class,
        SourceRuleEntity::class,
        LyricEntity::class,
        LyricTiming::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun lyricDao(): LyricDao
    abstract fun libraryDao(): LibraryDao

    companion object {
        internal val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN localFilePath TEXT")
                db.execSQL("ALTER TABLE tracks ADD COLUMN fileSizeBytes INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE tracks ADD COLUMN downloadedAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE lyrics (uid TEXT NOT NULL, manual INTEGER NOT NULL,
                    origin TEXT NOT NULL, raw TEXT NOT NULL, instrumental INTEGER NOT NULL,
                    clipRelative INTEGER NOT NULL, savedAt INTEGER NOT NULL, PRIMARY KEY(uid, manual))""")
                db.execSQL("""CREATE TABLE lyric_timing (uid TEXT NOT NULL PRIMARY KEY,
                    offsetMs INTEGER NOT NULL, clipRelative INTEGER)""")
            }
        }

        fun build(context: Context): AppDatabase = Room.databaseBuilder(
            context.applicationContext,
            AppDatabase::class.java,
            "teatime_music.db",
        )
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
            .build()
    }
}
