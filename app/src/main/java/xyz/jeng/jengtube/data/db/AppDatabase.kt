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

private val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `downloads` (`videoId` TEXT NOT NULL, `url` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                "`channelName` TEXT NOT NULL, `thumbnailUrl` TEXT, `durationSeconds` INTEGER NOT NULL, " +
                "`audioOnly` INTEGER NOT NULL, `quality` TEXT NOT NULL, `status` TEXT NOT NULL, " +
                "`bytesDone` INTEGER NOT NULL, `bytesTotal` INTEGER NOT NULL, `filePath` TEXT, `error` TEXT, " +
                "`createdAt` INTEGER NOT NULL, PRIMARY KEY(`videoId`))"
        )
    }
}

/** A video can now be downloaded twice: as video and as audio. Key = videoId, or videoId + ".a" for audio. */
private val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `downloads_new` (`downloadId` TEXT NOT NULL, `videoId` TEXT NOT NULL, `url` TEXT NOT NULL, " +
                "`title` TEXT NOT NULL, `channelName` TEXT NOT NULL, `thumbnailUrl` TEXT, `durationSeconds` INTEGER NOT NULL, " +
                "`audioOnly` INTEGER NOT NULL, `quality` TEXT NOT NULL, `status` TEXT NOT NULL, " +
                "`bytesDone` INTEGER NOT NULL, `bytesTotal` INTEGER NOT NULL, `filePath` TEXT, `error` TEXT, " +
                "`createdAt` INTEGER NOT NULL, PRIMARY KEY(`downloadId`))"
        )
        db.execSQL(
            "INSERT INTO `downloads_new` SELECT CASE WHEN audioOnly = 1 THEN videoId || '.a' ELSE videoId END, videoId, url, " +
                "title, channelName, thumbnailUrl, durationSeconds, audioOnly, quality, status, bytesDone, bytesTotal, " +
                "filePath, error, createdAt FROM `downloads`"
        )
        db.execSQL("DROP TABLE `downloads`")
        db.execSQL("ALTER TABLE `downloads_new` RENAME TO `downloads`")
    }
}

/**
 * Watch history is now kept per account. Older versions didn't record who watched, so everything so
 * far goes to [legacyOwner] ("" = signed out).
 */
private class Migration5To6(private val legacyOwner: () -> String) : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `watch_history_new` (`videoId` TEXT NOT NULL, `url` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                "`channelName` TEXT NOT NULL, `thumbnailUrl` TEXT, `durationSeconds` INTEGER NOT NULL, " +
                "`positionMs` INTEGER NOT NULL, `watchedAt` INTEGER NOT NULL, `account` TEXT NOT NULL, " +
                "PRIMARY KEY(`account`, `videoId`))"
        )
        db.execSQL(
            "INSERT INTO `watch_history_new` (videoId, url, title, channelName, thumbnailUrl, durationSeconds, positionMs, " +
                "watchedAt, account) SELECT videoId, url, title, channelName, thumbnailUrl, durationSeconds, positionMs, " +
                "watchedAt, ? FROM `watch_history`",
            arrayOf<Any?>(legacyOwner()),
        )
        db.execSQL("DROP TABLE `watch_history`")
        db.execSQL("ALTER TABLE `watch_history_new` RENAME TO `watch_history`")
    }
}

/** A video saved on the phone (or on its way there). */
@Entity(tableName = "downloads")
data class DownloadEntry(
    @PrimaryKey val downloadId: String,
    val videoId: String,
    val url: String,
    val title: String,
    val channelName: String,
    val thumbnailUrl: String?,
    val durationSeconds: Long,
    val audioOnly: Boolean,
    /** What was asked for: "720p" or "audio". */
    val quality: String,
    val status: String,
    val bytesDone: Long,
    val bytesTotal: Long,
    val filePath: String?,
    val error: String?,
    val createdAt: Long,
) {
    val isDone get() = status == DONE
    val isActive get() = status == QUEUED || status == DOWNLOADING
    val progress get() = if (bytesTotal > 0) (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f) else 0f

    companion object {
        const val QUEUED = "queued"
        const val DOWNLOADING = "downloading"
        const val DONE = "done"
        const val FAILED = "failed"

        fun idOf(videoId: String, audioOnly: Boolean) = if (audioOnly) "$videoId.a" else videoId
    }
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun all(): Flow<List<DownloadEntry>>

    @Query("SELECT * FROM downloads WHERE videoId = :videoId ORDER BY audioOnly")
    fun forVideo(videoId: String): Flow<List<DownloadEntry>>

    @Query("SELECT * FROM downloads WHERE videoId = :videoId ORDER BY audioOnly")
    suspend fun listForVideo(videoId: String): List<DownloadEntry>

    @Query("SELECT * FROM downloads WHERE downloadId = :id")
    suspend fun get(id: String): DownloadEntry?

    @Query("SELECT * FROM downloads WHERE status IN ('queued', 'downloading') ORDER BY createdAt")
    suspend fun pending(): List<DownloadEntry>

    @Upsert
    suspend fun upsert(entry: DownloadEntry)

    @Query("UPDATE downloads SET bytesDone = :done, bytesTotal = :total WHERE downloadId = :id")
    suspend fun progress(id: String, done: Long, total: Long)

    @Query("UPDATE downloads SET status = :status, error = :error WHERE downloadId = :id")
    suspend fun status(id: String, status: String, error: String? = null)

    @Query("UPDATE downloads SET status = 'done', filePath = :path, bytesDone = :size, bytesTotal = :size, error = NULL WHERE downloadId = :id")
    suspend fun finish(id: String, path: String, size: Long)

    @Query("DELETE FROM downloads WHERE downloadId = :id")
    suspend fun delete(id: String)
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

@Entity(tableName = "watch_history", primaryKeys = ["account", "videoId"])
data class WatchHistoryEntry(
    val videoId: String,
    val url: String,
    val title: String,
    val channelName: String,
    val thumbnailUrl: String?,
    val durationSeconds: Long,
    val positionMs: Long,
    val watchedAt: Long,
    /** Email of the account that watched it, "" when signed out. */
    val account: String = "",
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
    /**
     * Whether this video goes straight to the web player. An HTTP 403 is often temporary, so those
     * saved before [retry403Before] no longer count and the normal player is tried again.
     */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM fallback_videos WHERE videoId = :videoId " +
            "AND (addedAt >= :retry403Before OR IFNULL(reason, '') NOT LIKE '%Response code: 403%'))"
    )
    suspend fun contains(videoId: String, retry403Before: Long): Boolean

    /** Videos older versions saved only because the phone was offline at that moment. */
    @Query("DELETE FROM fallback_videos WHERE reason LIKE '%Unable to resolve host%' OR reason LIKE 'Failed to connect%' OR reason = 'timeout'")
    suspend fun forgetConnectionProblems()

    @Query("SELECT COUNT(*) FROM fallback_videos")
    fun count(): Flow<Int>

    @Upsert
    suspend fun add(entry: FallbackVideo)

    @Query("DELETE FROM fallback_videos WHERE videoId = :videoId")
    suspend fun remove(videoId: String)

    @Query("DELETE FROM fallback_videos")
    suspend fun clear()

    /** For backups. */
    @Query("SELECT * FROM fallback_videos")
    suspend fun everything(): List<FallbackVideo>

    @Upsert
    suspend fun addAll(entries: List<FallbackVideo>)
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

    /** For backups. */
    @Query("SELECT * FROM search_history")
    suspend fun everything(): List<SearchHistoryEntry>

    @Upsert
    suspend fun addAll(entries: List<SearchHistoryEntry>)
}

/** Use it through [xyz.jeng.jengtube.data.WatchHistory], which picks the active account. */
@Dao
interface WatchHistoryDao {
    @Query("SELECT * FROM watch_history WHERE account = :account ORDER BY watchedAt DESC LIMIT 200")
    fun all(account: String): Flow<List<WatchHistoryEntry>>

    @Query("SELECT * FROM watch_history WHERE account = :account AND videoId = :videoId")
    suspend fun get(account: String, videoId: String): WatchHistoryEntry?

    @Upsert
    suspend fun upsert(entry: WatchHistoryEntry)

    @Query("UPDATE watch_history SET positionMs = :positionMs, watchedAt = :now WHERE account = :account AND videoId = :videoId")
    suspend fun updatePosition(account: String, videoId: String, positionMs: Long, now: Long)

    @Query("DELETE FROM watch_history WHERE account = :account AND videoId = :videoId")
    suspend fun delete(account: String, videoId: String)

    @Query("DELETE FROM watch_history WHERE account = :account")
    suspend fun clear(account: String)

    @Query("UPDATE OR REPLACE watch_history SET account = :account WHERE account = ''")
    suspend fun adoptSignedOut(account: String)

    /** For backups: every account's. */
    @Query("SELECT * FROM watch_history")
    suspend fun everything(): List<WatchHistoryEntry>

    @Upsert
    suspend fun upsertAll(entries: List<WatchHistoryEntry>)
}

@Dao
interface ErrorLogDao {
    @Query("SELECT * FROM error_log ORDER BY time DESC LIMIT 100")
    fun all(): Flow<List<ErrorLogEntry>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: ErrorLogEntry)

    /** Keeps the newest 100, the ones the Error log shows. */
    @Query("DELETE FROM error_log WHERE id NOT IN (SELECT id FROM error_log ORDER BY time DESC LIMIT 100)")
    suspend fun trim()

    @Query("DELETE FROM error_log")
    suspend fun clear()
}

@Database(
    entities = [
        SearchHistoryEntry::class, WatchHistoryEntry::class, ErrorLogEntry::class, FallbackVideo::class,
        UploadNotification::class, DownloadEntry::class,
    ],
    version = AppDatabase.VERSION,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun searchHistoryDao(): SearchHistoryDao
    abstract fun watchHistoryDao(): WatchHistoryDao
    abstract fun errorLogDao(): ErrorLogDao
    abstract fun fallbackVideoDao(): FallbackVideoDao
    abstract fun uploadNotificationDao(): UploadNotificationDao
    abstract fun downloadDao(): DownloadDao

    companion object {
        /** Raise it with every schema change, and add a Migration below: there's no wiping fallback. */
        const val VERSION = 6
        const val NAME = "jengtube.db"

        /**
         * No destructive fallback: a missing migration used to silently delete watch history, resume
         * positions and the web-player list. Now it fails loudly (the crash is reported), and the old
         * file is copied aside first by [backUpBeforeUpgrade], so nothing is lost either way.
         */
        fun create(context: Context, legacyHistoryOwner: () -> String): AppDatabase {
            backUpBeforeUpgrade(context)
            return Room.databaseBuilder(context, AppDatabase::class.java, NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, Migration5To6(legacyHistoryOwner))
                .build()
        }

        /**
         * Before Room upgrades an older database, keep a copy of it as jengtube.db.before-v<N>
         * (the newest copy only). The version is read from the SQLite header (bytes 60-63), which
         * needs no database connection.
         */
        private fun backUpBeforeUpgrade(context: Context) {
            runCatching {
                val db = context.getDatabasePath(NAME)
                if (!db.exists() || db.length() < 100) return
                val header = ByteArray(64)
                java.io.RandomAccessFile(db, "r").use { it.readFully(header) }
                val version = java.nio.ByteBuffer.wrap(header, 60, 4).int
                if (version !in 1 until VERSION) return
                db.parentFile?.listFiles { f -> f.name.startsWith("$NAME.before-v") }?.forEach { it.delete() }
                for (suffix in listOf("", "-wal", "-shm")) {
                    val file = java.io.File(db.path + suffix)
                    if (file.exists()) file.copyTo(java.io.File(db.parent, "$NAME.before-v$version$suffix"), overwrite = true)
                }
            }
        }
    }
}
