package xyz.jeng.jengtube.data

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import xyz.jeng.jengtube.data.db.AppDatabase
import xyz.jeng.jengtube.data.db.SearchHistoryEntry
import xyz.jeng.jengtube.data.db.WatchHistoryEntry
import xyz.jeng.jengtube.data.settings.SettingsRepository
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BackupTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val settings = SettingsRepository(context)
    private val uri = Uri.parse("content://test/backup.json")

    /** The parts of the app a backup covers; a new one after [forgetEverything] is like a new phone. */
    private inner class Phone {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val filter = FeedFilter(context)
        val groups = ChannelGroups(context)
        val backup = Backup(context, db, settings, filter, groups, WatchTime(context), WatchHistory(db.watchHistoryDao(), settings))
    }

    private fun forgetEverything() = listOf("feed_filter", "channel_groups", "watch_time").forEach {
        context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun watched(position: Long, at: Long) = WatchHistoryEntry(
        videoId = "abc", url = "https://youtu.be/abc", title = "Title", channelName = "Channel", thumbnailUrl = null,
        durationSeconds = 100, positionMs = position, watchedAt = at, account = "me@example.com",
    )

    private fun export(phone: Phone) = runBlocking {
        val out = ByteArrayOutputStream()
        shadowOf(context.contentResolver).registerOutputStream(uri, out)
        phone.backup.export(uri)
        out.toByteArray()
    }

    private fun restore(phone: Phone, bytes: ByteArray) = runBlocking {
        shadowOf(context.contentResolver).registerInputStream(uri, ByteArrayInputStream(bytes))
        phone.backup.restore(uri)
    }

    @Test
    fun everythingComesBackOnANewPhone() = runBlocking {
        val old = Phone()
        old.db.watchHistoryDao().upsert(watched(position = 42_000, at = 7))
        old.db.searchHistoryDao().add(SearchHistoryEntry("cats", 5))
        old.filter.addKeyword("spoiler")
        old.groups.create("Tech", GroupChannel("UC1", "One", null))
        settings.setDefaultQuality("1080p")
        val bytes = export(old)
        old.db.close()

        forgetEverything()
        settings.setDefaultQuality("360p")
        val fresh = Phone()
        restore(fresh, bytes)

        assertEquals(listOf(watched(position = 42_000, at = 7)), fresh.db.watchHistoryDao().everything())
        assertEquals(listOf(SearchHistoryEntry("cats", 5)), fresh.db.searchHistoryDao().everything())
        assertEquals(listOf("spoiler"), fresh.filter.hidden.value.keywords)
        assertEquals(listOf("UC1"), fresh.groups.groups.value.single().channels.map { it.id })
        assertEquals("1080p", settings.current().defaultQuality)
        fresh.db.close()
    }

    @Test
    fun restoringKeepsWhatWasWatchedLater() = runBlocking {
        val phone = Phone()
        phone.db.watchHistoryDao().upsert(watched(position = 10_000, at = 1))
        val bytes = export(phone)
        phone.db.watchHistoryDao().upsert(watched(position = 90_000, at = 2))
        restore(phone, bytes)
        assertEquals(90_000L, phone.db.watchHistoryDao().everything().single().positionMs)
        phone.db.close()
    }

    @Test
    fun otherFilesAreRefused() {
        val phone = Phone()
        val result = runCatching { restore(phone, "{}".toByteArray()) }
        assertTrue(result.exceptionOrNull() is Backup.NotABackup)
        phone.db.close()
    }
}
