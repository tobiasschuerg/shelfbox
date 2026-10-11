package com.tobiasschuerg.shelfdrive.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/** Raw JSON of an API response, so browsing works offline and a slow car connection shows something right away. */
@Entity(tableName = "cache", primaryKeys = ["key"])
data class CacheEntry(
    val key: String,
    val json: String,
    val fetchedAt: Long,
)

/** Progress that could not be sent yet. Episode id is empty for books. */
@Entity(tableName = "pending_progress", primaryKeys = ["itemId", "episodeId"])
data class PendingProgress(
    val itemId: String,
    val episodeId: String,
    val currentTime: Double,
    val duration: Double,
    val isFinished: Boolean,
    val updatedAt: Long,
)

@Entity(tableName = "download", primaryKeys = ["itemId", "episodeId"])
data class DownloadEntity(
    val itemId: String,
    val episodeId: String,
    val libraryId: String?,
    val title: String,
    val author: String?,
    /** A [com.tobiasschuerg.shelfdrive.api.PlaybackSession] snapshot, enough to play without the server. */
    val sessionJson: String,
    val addedAt: Long,
    /** Downloaded automatically, and removed again once played. A manual download of the same title clears it. */
    @ColumnInfo(defaultValue = "0")
    val auto: Boolean = false,
)

@Dao
interface CacheDao {
    @Query("SELECT * FROM cache WHERE `key` = :key")
    suspend fun get(key: String): CacheEntry?

    @Upsert
    suspend fun put(entry: CacheEntry)

    @Query("DELETE FROM cache")
    suspend fun clear()

    /** Keeps entries as offline fallback but makes the next load ask the server. */
    @Query("UPDATE cache SET fetchedAt = 0")
    suspend fun expireAll()

    @Query("UPDATE cache SET fetchedAt = 0 WHERE `key` = :key")
    suspend fun expire(key: String)
}

@Dao
interface PendingProgressDao {
    @Query("SELECT * FROM pending_progress ORDER BY updatedAt")
    suspend fun all(): List<PendingProgress>

    @Query("SELECT * FROM pending_progress WHERE itemId = :itemId AND episodeId = :episodeId")
    suspend fun get(itemId: String, episodeId: String): PendingProgress?

    @Upsert
    suspend fun put(progress: PendingProgress)

    @Query("DELETE FROM pending_progress WHERE itemId = :itemId AND episodeId = :episodeId AND updatedAt <= :updatedAt")
    suspend fun delete(itemId: String, episodeId: String, updatedAt: Long)

    @Query("DELETE FROM pending_progress")
    suspend fun clear()
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM download ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM download ORDER BY addedAt DESC")
    suspend fun all(): List<DownloadEntity>

    @Query("SELECT * FROM download WHERE itemId = :itemId AND episodeId = :episodeId")
    suspend fun get(itemId: String, episodeId: String): DownloadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(download: DownloadEntity)

    @Query("DELETE FROM download WHERE itemId = :itemId AND episodeId = :episodeId")
    suspend fun delete(itemId: String, episodeId: String)
}

@Database(
    entities = [CacheEntry::class, PendingProgress::class, DownloadEntity::class],
    version = 2,
)
abstract class ShelfDatabase : RoomDatabase() {
    abstract fun cache(): CacheDao
    abstract fun pendingProgress(): PendingProgressDao
    abstract fun downloads(): DownloadDao
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE download ADD COLUMN auto INTEGER NOT NULL DEFAULT 0")
    }
}
