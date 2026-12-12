package xyz.jeng.jengtube.data.db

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
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

private val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `fallback_videos` (`videoId` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, " +
                "`reason` TEXT, PRIMARY KEY(`videoId`))"
        )
    }
}

private val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `upload_notifications` (`videoId` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                "`channelName` TEXT NOT NULL, `channelAvatarUrl` TEXT, `thumbnailUrl` TEXT, `publishedAt` INTEGER NOT NULL, " +
                "`read` INTEGER NOT NULL, PRIMARY KEY(`videoId`))"
        )
    }
}

/** A new upload from a subscribed channel, for the Notifications tab. */
@Entity(tableName = "upload_notifications")
data class UploadNotification(
    @PrimaryKey val videoId: String,
    val title: String,
    val channelName: String,
    val channelAvatarUrl: String?,
    val thumbnailUrl: String?,
    /** Epoch millis. */
    val publishedAt: Long,
    val read: Boolean,
) {
    val url get() = "https://www.youtube.com/watch?v=$videoId"
}

@Dao
interface UploadNotificationDao {
    @Query("SELECT * FROM upload_notifications ORDER BY publishedAt DESC LIMIT 300")
    fun all(): Flow<List<UploadNotification>>

    @Query("SELECT COUNT(*) FROM upload_notifications WHERE read = 0")
    fun unreadCount(): Flow<Int>

    @Query("SELECT videoId FROM upload_notifications WHERE videoId IN (:ids)")
    suspend fun existing(ids: List<String>): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(items: List<UploadNotification>)

    @Query("UPDATE upload_notifications SET read = 1 WHERE read = 0")
    suspend fun markAllRead()

    @Query("DELETE FROM upload_notifications WHERE publishedAt < :before")
    suspend fun deleteOlderThan(before: Long)

    @Query("DELETE FROM upload_notifications")
    suspend fun clear()
}

@Entity(tableName = "search_history")
data class SearchHistoryEntry(
    @PrimaryKey val query: String,
    val searchedAt: Long,
)

@Entity(tableName = "watch_history")
data class WatchHistoryEntry(
    @PrimaryKey val videoId: String,
    val url: String,
    val title: String,
    val channelName: String,
    val thumbnailUrl: String?,
    val durationSeconds: Long,
    val positionMs: Long,
    val watchedAt: Long,
)

@Entity(tableName = "error_log")
data class ErrorLogEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val time: Long,
    val videoUrl: String?,
    val stage: String,
    val message: String,
    val stackTrace: String,
)

/** Videos that failed in the native player and go straight to the web player next time. */
@Entity(tableName = "fallback_videos")
data class FallbackVideo(
    @PrimaryKey val videoId: String,
    val addedAt: Long,
    val reason: String?,
)

@Dao
interface FallbackVideoDao {
    @Query("SELECT EXISTS(SELECT 1 FROM fallback_videos WHERE videoId = :videoId)")
    suspend fun contains(videoId: String): Boolean

    @Query("SELECT COUNT(*) FROM fallback_videos")
    fun count(): Flow<Int>

    @Upsert
    suspend fun add(entry: FallbackVideo)

    @Query("DELETE FROM fallback_videos WHERE videoId = :videoId")
    suspend fun remove(videoId: String)

    @Query("DELETE FROM fallback_videos")
    suspend fun clear()
}

@Dao
interface SearchHistoryDao {
    @Query("SELECT * FROM search_history ORDER BY searchedAt DESC LIMIT 30")
    fun recent(): Flow<List<SearchHistoryEntry>>

    @Upsert
    suspend fun add(entry: SearchHistoryEntry)

    @Query("DELETE FROM search_history WHERE `query` = :query")
    suspend fun delete(query: String)

    @Query("DELETE FROM search_history")
    suspend fun clear()
}

@Dao
interface WatchHistoryDao {
    @Query("SELECT * FROM watch_history ORDER BY watchedAt DESC LIMIT 200")
    fun all(): Flow<List<WatchHistoryEntry>>

    @Query("SELECT * FROM watch_history WHERE videoId = :videoId")
    suspend fun get(videoId: String): WatchHistoryEntry?

    @Upsert
    suspend fun upsert(entry: WatchHistoryEntry)

    @Query("UPDATE watch_history SET positionMs = :positionMs, watchedAt = :now WHERE videoId = :videoId")
    suspend fun updatePosition(videoId: String, positionMs: Long, now: Long)

    @Query("DELETE FROM watch_history WHERE videoId = :videoId")
    suspend fun delete(videoId: String)

    @Query("DELETE FROM watch_history")
    suspend fun clear()
}

@Dao
interface ErrorLogDao {
    @Query("SELECT * FROM error_log ORDER BY time DESC LIMIT 100")
    fun all(): Flow<List<ErrorLogEntry>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: ErrorLogEntry)

    @Query("DELETE FROM error_log")
    suspend fun clear()
}

@Database(
    entities = [
        SearchHistoryEntry::class, WatchHistoryEntry::class, ErrorLogEntry::class, FallbackVideo::class,
        UploadNotification::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun searchHistoryDao(): SearchHistoryDao
    abstract fun watchHistoryDao(): WatchHistoryDao
    abstract fun errorLogDao(): ErrorLogDao
    abstract fun fallbackVideoDao(): FallbackVideoDao
    abstract fun uploadNotificationDao(): UploadNotificationDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "jengtube.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}
