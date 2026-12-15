package xyz.jeng.jengtube.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import xyz.jeng.jengtube.data.db.AppDatabase
import xyz.jeng.jengtube.data.db.FallbackVideo
import xyz.jeng.jengtube.data.db.SearchHistoryEntry
import xyz.jeng.jengtube.data.db.WatchHistoryEntry
import xyz.jeng.jengtube.data.settings.AppSettings
import xyz.jeng.jengtube.data.settings.SettingsRepository
import xyz.jeng.jengtube.i18n.I18n

/**
 * Everything that only lives on this phone, in one JSON file you can keep somewhere safe:
 * settings, watch history (with resume positions, which "For you" is built from), search history,
 * blocked and hidden channels, videos and words, channel groups, watch-time stats, and the videos
 * that always open in the web player.
 *
 * Watch history is kept per account, so each entry says which one (its email).
 *
 * Not included: Google accounts (sign in again), downloads (the files themselves), the error log,
 * and caches. Restoring adds to what's on the phone; it never deletes anything.
 */
class Backup(
    private val context: Context,
    private val database: AppDatabase,
    private val settings: SettingsRepository,
    private val feedFilter: FeedFilter,
    private val channelGroups: ChannelGroups,
    private val watchTime: WatchTime,
    private val watchHistory: WatchHistory,
) {
    data class Counts(val watched: Int, val searches: Int, val hidden: Int, val webPlayer: Int)

    /** What a restore did; [language] is set when the backup's language differs (the app must restart). */
    data class Restored(val counts: Counts, val language: String?)

    class NotABackup : Exception("This file isn't a JengTube backup")

    suspend fun export(to: Uri): Counts = withContext(Dispatchers.IO) {
        val watched = database.watchHistoryDao().everything()
        val searches = database.searchHistoryDao().everything()
        val web = database.fallbackVideoDao().everything()
        val s = settings.current()
        val json = JSONObject()
            .put("app", APP)
            .put("format", FORMAT)
            .put("exportedAt", System.currentTimeMillis())
            .put("settings", JSONObject()
                .put("language", I18n.choice)
                .put("defaultQuality", s.defaultQuality)
                .put("backgroundPlay", s.backgroundPlay)
                .put("autoPip", s.autoPip)
                .put("autoplay", s.autoplay)
                .put("sponsorBlock", s.sponsorBlock)
                .put("sponsorSkip", JSONArray(s.sponsorSkip.sorted()))
                .put("downloadQuality", s.downloadQuality)
                .put("sendErrorReports", s.sendErrorReports)
                .put("watchLimitMinutes", watchTime.limitMinutes.value))
            .put("watchHistory", JSONArray().apply {
                watched.forEach {
                    put(JSONObject()
                        .put("videoId", it.videoId)
                        .put("url", it.url)
                        .put("title", it.title)
                        .put("channelName", it.channelName)
                        .put("thumbnailUrl", it.thumbnailUrl)
                        .put("durationSeconds", it.durationSeconds)
                        .put("positionMs", it.positionMs)
                        .put("watchedAt", it.watchedAt)
                        .put("account", it.account))
                }
            })
            .put("searchHistory", JSONArray().apply {
                searches.forEach { put(JSONObject().put("query", it.query).put("searchedAt", it.searchedAt)) }
            })
            .put("webPlayerVideos", JSONArray().apply {
                web.forEach { put(JSONObject().put("videoId", it.videoId).put("addedAt", it.addedAt).put("reason", it.reason)) }
            })
            .put("hidden", JSONObject(feedFilter.exportJson()))
            .put("channelGroups", JSONArray(channelGroups.exportJson()))
            .put("watchTime", JSONObject(watchTime.exportJson()))
        val out = context.contentResolver.openOutputStream(to, "wt") ?: error("Couldn't open the file to write")
        out.use { it.write(json.toString(1).toByteArray(Charsets.UTF_8)) }
        Counts(watched.size, searches.size, feedFilter.hidden.value.let { it.videos.size + it.notRecommended.size + it.blocked.size }, web.size)
    }

    suspend fun restore(from: Uri): Restored = withContext(Dispatchers.IO) {
        val text = context.contentResolver.openInputStream(from)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: error("Couldn't open the file")
        val json = runCatching { JSONObject(text) }.getOrNull()
        if (json == null || json.optString("app") != APP) throw NotABackup()

        // Backups from before histories were per account: they go to the account in use.
        val owner = watchHistory.owner()
        val watched = json.optJSONArray("watchHistory").objects().mapNotNull { o ->
            val id = o.str("videoId") ?: return@mapNotNull null
            WatchHistoryEntry(
                videoId = id,
                url = o.str("url") ?: "https://www.youtube.com/watch?v=$id",
                title = o.str("title").orEmpty(),
                channelName = o.str("channelName").orEmpty(),
                thumbnailUrl = o.str("thumbnailUrl"),
                durationSeconds = o.optLong("durationSeconds"),
                positionMs = o.optLong("positionMs"),
                watchedAt = o.optLong("watchedAt"),
                account = if (o.has("account")) o.optString("account") else owner,
            )
        }
        val searches = json.optJSONArray("searchHistory").objects().mapNotNull { o ->
            o.str("query")?.let { SearchHistoryEntry(it, o.optLong("searchedAt")) }
        }
        val web = json.optJSONArray("webPlayerVideos").objects().mapNotNull { o ->
            o.str("videoId")?.let { FallbackVideo(it, o.optLong("addedAt"), o.str("reason")) }
        }

        var newWatched = 0
        var newSearches = 0
        database.withTransaction {
            // Where the same video is in both, the more recent entry wins.
            val existing = database.watchHistoryDao().everything().associateBy { it.account to it.videoId }
            val newer = watched.filter { e -> existing[e.account to e.videoId].let { it == null || e.watchedAt > it.watchedAt } }
            newWatched = watched.count { (it.account to it.videoId) !in existing }
            database.watchHistoryDao().upsertAll(newer)

            val existingSearches = database.searchHistoryDao().everything().associateBy { it.query }
            newSearches = searches.count { it.query !in existingSearches }
            database.searchHistoryDao().addAll(
                searches.filter { e -> existingSearches[e.query].let { it == null || e.searchedAt > it.searchedAt } }
            )
            database.fallbackVideoDao().addAll(web)
        }
        val hidden = json.optJSONObject("hidden")?.let { feedFilter.importJson(it.toString()) } ?: 0
        json.optJSONArray("channelGroups")?.let { channelGroups.importJson(it.toString()) }
        json.optJSONObject("watchTime")?.let { watchTime.importJson(it.toString()) }

        var language: String? = null
        json.optJSONObject("settings")?.let { o ->
            val d = AppSettings()
            settings.restore(
                AppSettings(
                    defaultQuality = o.str("defaultQuality") ?: d.defaultQuality,
                    backgroundPlay = o.optBoolean("backgroundPlay", d.backgroundPlay),
                    autoPip = o.optBoolean("autoPip", d.autoPip),
                    autoplay = o.optBoolean("autoplay", d.autoplay),
                    sponsorBlock = o.optBoolean("sponsorBlock", d.sponsorBlock),
                    sponsorSkip = o.optJSONArray("sponsorSkip")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
                        ?: d.sponsorSkip,
                    downloadQuality = o.str("downloadQuality") ?: d.downloadQuality,
                    sendErrorReports = o.optBoolean("sendErrorReports", d.sendErrorReports),
                )
            )
            if (o.has("watchLimitMinutes")) watchTime.setLimitMinutes(o.optInt("watchLimitMinutes"))
            o.str("language")?.takeIf { it != I18n.choice && it in setOf(I18n.SYSTEM, I18n.ENGLISH, I18n.THAI) }?.let { language = it }
        }
        Restored(Counts(newWatched, newSearches, hidden, web.size), language)
    }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun JSONObject.str(name: String): String? =
        if (has(name) && !isNull(name)) optString(name).takeIf { it.isNotEmpty() } else null

    companion object {
        private const val APP = "JengTube"
        /** Raise when the file's layout changes in a way older versions can't read. */
        private const val FORMAT = 1

        /** e.g. "JengTube-backup-2026-12-14.json" */
        fun fileName(): String =
            "JengTube-backup-" + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) + ".json"
    }
}
