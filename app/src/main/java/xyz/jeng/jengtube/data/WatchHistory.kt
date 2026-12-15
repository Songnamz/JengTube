package xyz.jeng.jengtube.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import xyz.jeng.jengtube.data.db.WatchHistoryDao
import xyz.jeng.jengtube.data.db.WatchHistoryEntry
import xyz.jeng.jengtube.data.settings.SettingsRepository

/**
 * The active account's watch history. YouTube doesn't share its own history with other apps, so this
 * is what was watched in JengTube, kept separately for each account ("" = signed out).
 */
class WatchHistory(private val dao: WatchHistoryDao, private val settings: SettingsRepository) {
    /** Whose history is in use now. Read from disk, so it's right before sign-in finishes at launch. */
    suspend fun owner(): String = settings.activeAccount.first()

    /** Newest first; switches by itself when the account changes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun all(): Flow<List<WatchHistoryEntry>> = settings.activeAccount.flatMapLatest { dao.all(it) }

    suspend fun get(videoId: String): WatchHistoryEntry? = dao.get(owner(), videoId)

    /** Saves [entry] for the active account, and returns that account. */
    suspend fun record(entry: WatchHistoryEntry): String {
        val owner = owner()
        dao.upsert(entry.copy(account = owner))
        return owner
    }

    /** [account]: who started the video, which may no longer be the active account. */
    suspend fun updatePosition(account: String, videoId: String, positionMs: Long) =
        dao.updatePosition(account, videoId, positionMs, System.currentTimeMillis())

    suspend fun delete(videoId: String) = dao.delete(owner(), videoId)

    suspend fun clear() = dao.clear(owner())

    /** What was watched signed out joins the first account that signs in. */
    suspend fun adoptSignedOut(account: String) = dao.adoptSignedOut(account)
}
