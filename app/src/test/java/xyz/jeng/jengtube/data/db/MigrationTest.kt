package xyz.jeng.jengtube.data.db

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Upgrading keeps your data. Opening the database also makes Room compare every table with what it expects. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** A database as an older version left it, with the [tables] (all if null) of schema 5. */
    private fun createOld(version: Int, tables: Set<String>? = null) {
        val file = context.getDatabasePath(AppDatabase.NAME)
        file.parentFile!!.mkdirs()
        val schema = JSONObject(File("schemas/xyz.jeng.jengtube.data.db.AppDatabase/5.json").readText())
        val entities = schema.getJSONObject("database").getJSONArray("entities")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val name = entity.getString("tableName")
                if (tables == null || name in tables) db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", name))
            }
            db.execSQL(
                "INSERT INTO watch_history (videoId, url, title, channelName, thumbnailUrl, durationSeconds, positionMs, watchedAt) " +
                    "VALUES ('abc', 'https://youtu.be/abc', 'Title', 'Channel', NULL, 100, 42000, 7)"
            )
            db.version = version
        }
    }

    private fun checkUpgrade(from: Int) = runBlocking {
        val db = AppDatabase.create(context) { "me@example.com" }
        try {
            val entry = db.watchHistoryDao().everything().single()
            assertEquals("abc", entry.videoId)
            assertEquals(42_000L, entry.positionMs)
            assertEquals("me@example.com", entry.account)
        } finally {
            db.close()
        }
        assertTrue(File(context.getDatabasePath(AppDatabase.NAME).parentFile, "${AppDatabase.NAME}.before-v$from").exists())
    }

    @Test
    fun fromVersion5() {
        createOld(5)
        checkUpgrade(5)
    }

    /** Through every upgrade. The first version's three tables hadn't changed by version 5. */
    @Test
    fun fromVersion1() {
        createOld(1, setOf("search_history", "watch_history", "error_log"))
        checkUpgrade(1)
    }

    @Test
    fun errorLogKeepsTheNewest100() = runBlocking {
        val db = AppDatabase.create(context) { "" }
        try {
            val dao = db.errorLogDao()
            for (i in 1L..120L) dao.insert(ErrorLogEntry(time = i, videoUrl = null, stage = "s", message = "m", stackTrace = ""))
            dao.trim()
            db.openHelper.readableDatabase.query("SELECT COUNT(*), MIN(time) FROM error_log").use {
                it.moveToFirst()
                assertEquals(100, it.getInt(0))
                assertEquals(21, it.getInt(1))
            }
        } finally {
            db.close()
        }
    }
}
