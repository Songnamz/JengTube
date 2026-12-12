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
import kotlinx.coroutines.flow.Flow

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
    entities = [SearchHistoryEntry::class, WatchHistoryEntry::class, ErrorLogEntry::class],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun searchHistoryDao(): SearchHistoryDao
    abstract fun watchHistoryDao(): WatchHistoryDao
    abstract fun errorLogDao(): ErrorLogDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "jengtube.db")
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}
