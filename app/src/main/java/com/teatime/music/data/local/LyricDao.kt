package com.teatime.music.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction

@Entity(tableName = "lyrics", primaryKeys = ["uid", "manual"])
data class LyricEntity(
    val uid: String,
    val manual: Boolean,
    val origin: String,
    val raw: String,
    val instrumental: Boolean,
    val clipRelative: Boolean,
    val savedAt: Long,
)

@Entity(tableName = "lyric_timing")
data class LyricTiming(
    @PrimaryKey val uid: String,
    val offsetMs: Long = 0,
    val clipRelative: Boolean? = null,
)

@Dao
abstract class LyricDao {
    @Query("SELECT * FROM lyrics WHERE uid=:uid AND (manual=1 OR savedAt>=:since) ORDER BY manual DESC LIMIT 1")
    abstract suspend fun find(uid: String, since: Long): LyricEntity?

    @Query("SELECT * FROM lyric_timing WHERE uid=:uid")
    abstract suspend fun timing(uid: String): LyricTiming?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun saveTiming(value: LyricTiming)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insert(value: LyricEntity)

    @Query("DELETE FROM lyrics WHERE manual=0 AND uid NOT IN (SELECT uid FROM lyrics WHERE manual=0 ORDER BY savedAt DESC, rowid DESC LIMIT 250)")
    protected abstract suspend fun prune()

    @Transaction
    open suspend fun save(value: LyricEntity) {
        insert(value)
        if (!value.manual) prune()
    }

    @Query("DELETE FROM lyrics WHERE manual=1 AND uid=:uid")
    abstract suspend fun unbind(uid: String)

    @Query("DELETE FROM lyrics WHERE manual=0")
    abstract suspend fun clearCache(): Int
}
