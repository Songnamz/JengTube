package xyz.jeng.jengtube.account

import xyz.jeng.jengtube.i18n.tr

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import xyz.jeng.jengtube.data.AvatarCache
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.extractor.DownloaderImpl
import java.time.Duration
import java.time.Instant

data class Channel(val id: String, val title: String, val avatarUrl: String?) {
    val url get() = "https://www.youtube.com/channel/$id"
}

data class Playlist(val id: String, val title: String, val count: Int, val thumbnailUrl: String?)

enum class Rating(val api: String) { LIKE("like"), DISLIKE("dislike"), NONE("none") }

class YoutubeApiException(val code: Int, message: String) : Exception(message)

/**
 * The few YouTube Data API v3 calls JengTube uses, with the signed-in account's token.
 * Quota (10,000 units/day free): reads cost 1, likes/subscribes/playlist edits cost 50.
 */
class YoutubeDataApi(private val account: GoogleAccount) {
    private val client get() = DownloaderImpl.getInstance().client

    // --- Profile -----------------------------------------------------------------------------

    suspend fun myProfile(): Profile? {
        val item = get("channels", "part" to "snippet", "mine" to "true").optJSONArray("items")?.optJSONObject(0)
            ?: return null
        val snippet = item.getJSONObject("snippet")
        return Profile(item.optString("id"), snippet.optString("title"), snippet.thumbnail())
    }

    /** View count and publish time (ISO) for up to 50 videos per request (1 quota unit each). */
    suspend fun videoStats(ids: List<String>): Map<String, Pair<Long, String?>> {
        val out = mutableMapOf<String, Pair<Long, String?>>()
        ids.distinct().chunked(50).forEach { chunk ->
            val json = get("videos", "part" to "snippet,statistics", "id" to chunk.joinToString(","), "maxResults" to "50")
            json.optJSONArray("items").forEachObject { item ->
                val views = item.optJSONObject("statistics")?.optString("viewCount")?.toLongOrNull() ?: -1L
                val published = item.optJSONObject("snippet")?.optString("publishedAt")?.takeIf { it.isNotEmpty() }
                out[item.optString("id")] = views to published
            }
        }
        return out
    }

    /** YouTube's category id (e.g. "10" = Music) for up to 50 videos per request (1 quota unit each). */
    suspend fun videoCategories(ids: List<String>): Map<String, String> {
        val out = mutableMapOf<String, String>()
        ids.distinct().chunked(50).forEach { chunk ->
            val json = get("videos", "part" to "snippet", "id" to chunk.joinToString(","), "maxResults" to "50")
            json.optJSONArray("items").forEachObject { item ->
                item.optJSONObject("snippet")?.optString("categoryId")?.takeIf { it.isNotEmpty() }
                    ?.let { out[item.optString("id")] = it }
            }
        }
        return out
    }

    /** Profile pictures for up to 50 channel ids per request (1 quota unit each). */
    suspend fun channelAvatars(ids: List<String>): Map<String, String> {
        val out = mutableMapOf<String, String>()
        ids.distinct().chunked(50).forEach { chunk ->
            val json = get("channels", "part" to "snippet", "id" to chunk.joinToString(","), "maxResults" to "50")
            json.optJSONArray("items").forEachObject { item ->
                item.optJSONObject("snippet")?.thumbnail()?.let { out[item.optString("id")] = it }
            }
        }
        return out
    }

    // --- Subscriptions -----------------------------------------------------------------------

    suspend fun subscriptions(): List<Channel> {
        val channels = mutableListOf<Channel>()
        var pageToken: String? = null
        do {
            val json = get(
                "subscriptions", "part" to "snippet", "mine" to "true", "maxResults" to "50",
                "order" to "alphabetical", "pageToken" to pageToken,
            )
            json.optJSONArray("items").forEachObject { item ->
                val snippet = item.getJSONObject("snippet")
                val id = snippet.optJSONObject("resourceId")?.optString("channelId").orEmpty()
                if (id.isNotEmpty()) {
                    val channel = Channel(id, snippet.optString("title"), snippet.thumbnail())
                    AvatarCache.put(channel.url, channel.avatarUrl)
                    channels += channel
                }
            }
            pageToken = json.optString("nextPageToken").ifEmpty { null }
        } while (pageToken != null && channels.size < 1000)
        return channels
    }

    /**
     * Newest regular videos from these channels, newest first. Uses each channel's "UULF"
     * playlist, which holds only long-form uploads: no Shorts, no live streams.
     */
    suspend fun feed(channels: List<Channel>, perChannel: Int = 6): List<VideoItem> =
        feedDated(channels, perChannel).map { it.item }

    /** Like [feed], with each video's publish time. */
    suspend fun feedDated(channels: List<Channel>, perChannel: Int = 6): List<Dated> = coroutineScope {
        val limit = Semaphore(8)
        channels.map { channel ->
            async {
                limit.withPermit {
                    runCatching {
                        playlistItems("UULF" + channel.id.removePrefix("UC"), perChannel, channel).items
                    }.getOrDefault(emptyList())
                }
            }
        }.awaitAll().flatten()
            .sortedByDescending { it.publishedAt }
            .distinctBy { it.item.id }
    }

    /** The subscription id if subscribed to this channel, else null. */
    suspend fun subscriptionId(channelId: String): String? =
        get("subscriptions", "part" to "id", "mine" to "true", "forChannelId" to channelId)
            .optJSONArray("items")?.optJSONObject(0)?.optString("id")?.ifEmpty { null }

    suspend fun subscribe(channelId: String): String {
        val body = JSONObject().put(
            "snippet",
            JSONObject().put("resourceId", JSONObject().put("kind", "youtube#channel").put("channelId", channelId)),
        )
        return send("POST", "subscriptions", body, "part" to "snippet").optString("id")
    }

    suspend fun unsubscribe(subscriptionId: String) {
        send("DELETE", "subscriptions", null, "id" to subscriptionId)
    }

    // --- Ratings -----------------------------------------------------------------------------

    suspend fun rating(videoId: String): Rating {
        val value = get("videos/getRating", "id" to videoId).optJSONArray("items")?.optJSONObject(0)?.optString("rating")
        return Rating.entries.firstOrNull { it.api == value } ?: Rating.NONE
    }

    suspend fun rate(videoId: String, rating: Rating) {
        send("POST", "videos/rate", null, "id" to videoId, "rating" to rating.api)
    }

    suspend fun likedVideos(): List<VideoItem> {
        val json = get("videos", "part" to "snippet,contentDetails,statistics", "myRating" to "like", "maxResults" to "50")
        val out = mutableListOf<VideoItem>()
        json.optJSONArray("items").forEachObject { item ->
            val snippet = item.getJSONObject("snippet")
            val id = item.optString("id")
            val seconds = runCatching { Duration.parse(item.getJSONObject("contentDetails").optString("duration")).seconds }.getOrDefault(-1L)
            out += VideoItem(
                url = "https://www.youtube.com/watch?v=$id",
                id = id,
                title = snippet.optString("title"),
                thumbnailUrl = snippet.thumbnail(),
                channelName = snippet.optString("channelTitle"),
                channelUrl = "https://www.youtube.com/channel/" + snippet.optString("channelId"),
                channelAvatarUrl = AvatarCache.get("https://www.youtube.com/channel/" + snippet.optString("channelId")),
                viewCount = item.optJSONObject("statistics")?.optString("viewCount")?.toLongOrNull() ?: -1,
                durationSeconds = seconds,
                uploadedText = relativeTime(snippet.optString("publishedAt")),
                isLive = false,
            )
        }
        return out
    }

    // --- Playlists ---------------------------------------------------------------------------

    @Volatile private var playlistsCache: CachedPlaylists? = null

    private class CachedPlaylists(val account: String?, val savedAt: Long, val list: List<Playlist>)

    /** The active account's playlists loaded in the last few minutes, for showing screens without waiting. */
    fun cachedPlaylists(): List<Playlist>? =
        playlistsCache
            ?.takeIf { it.account == account.currentEmail && System.currentTimeMillis() - it.savedAt < 5 * 60_000 }
            ?.list

    suspend fun myPlaylists(): List<Playlist> {
        cachedPlaylists()?.let { return it }
        val email = account.currentEmail
        val list = loadPlaylists()
        // Switched account while loading: don't keep the other account's list.
        if (email == account.currentEmail) playlistsCache = CachedPlaylists(email, System.currentTimeMillis(), list)
        return list
    }

    fun forgetPlaylists() {
        playlistsCache = null
    }

    private suspend fun loadPlaylists(): List<Playlist> {
        val out = mutableListOf<Playlist>()
        var pageToken: String? = null
        do {
            val json = get(
                "playlists", "part" to "snippet,contentDetails", "mine" to "true", "maxResults" to "50",
                "pageToken" to pageToken,
            )
            json.optJSONArray("items").forEachObject { item ->
                val snippet = item.getJSONObject("snippet")
                out += Playlist(
                    id = item.optString("id"),
                    title = snippet.optString("title"),
                    count = item.optJSONObject("contentDetails")?.optInt("itemCount") ?: 0,
                    thumbnailUrl = snippet.thumbnail(),
                )
            }
            pageToken = json.optString("nextPageToken").ifEmpty { null }
        } while (pageToken != null && out.size < 500)
        return out
    }

    suspend fun createPlaylist(title: String): Playlist {
        val body = JSONObject()
            .put("snippet", JSONObject().put("title", title))
            .put("status", JSONObject().put("privacyStatus", "private"))
        val json = send("POST", "playlists", body, "part" to "snippet,status")
        forgetPlaylists()
        return Playlist(json.optString("id"), title, 0, null)
    }

    suspend fun addToPlaylist(playlistId: String, videoId: String) {
        val body = JSONObject().put(
            "snippet",
            JSONObject()
                .put("playlistId", playlistId)
                .put("resourceId", JSONObject().put("kind", "youtube#video").put("videoId", videoId)),
        )
        send("POST", "playlistItems", body, "part" to "snippet")
        forgetPlaylists()
    }

    data class Dated(val item: VideoItem, val publishedAt: Instant)

    data class ItemsPage(val items: List<Dated>, val nextPageToken: String?)

    suspend fun playlistVideos(playlistId: String): List<VideoItem> {
        val out = mutableListOf<VideoItem>()
        var token: String? = null
        do {
            val page = playlistItems(playlistId, 50, null, token)
            out += page.items.map { it.item }
            token = page.nextPageToken
        } while (token != null && out.size < 500)
        return out
    }

    private suspend fun playlistItems(playlistId: String, max: Int, channel: Channel?, pageToken: String? = null): ItemsPage {
        val json = get(
            "playlistItems", "part" to "snippet,contentDetails", "playlistId" to playlistId,
            "maxResults" to max.toString(), "pageToken" to pageToken,
        )
        val out = mutableListOf<Dated>()
        json.optJSONArray("items").forEachObject { item ->
            val snippet = item.getJSONObject("snippet")
            val videoId = item.optJSONObject("contentDetails")?.optString("videoId")
                ?: snippet.optJSONObject("resourceId")?.optString("videoId")
                ?: return@forEachObject
            val title = snippet.optString("title")
            if (title == "Private video" || title == "Deleted video") return@forEachObject
            val published = item.optJSONObject("contentDetails")?.optString("videoPublishedAt")
                ?.ifEmpty { null } ?: snippet.optString("publishedAt")
            val ownerId = snippet.optString("videoOwnerChannelId").ifEmpty { channel?.id.orEmpty() }
            val ownerUrl = "https://www.youtube.com/channel/$ownerId"
            out += Dated(
                VideoItem(
                    url = "https://www.youtube.com/watch?v=$videoId",
                    id = videoId,
                    title = title,
                    thumbnailUrl = snippet.thumbnail(),
                    channelName = snippet.optString("videoOwnerChannelTitle").ifEmpty { channel?.title.orEmpty() },
                    channelUrl = ownerUrl,
                    channelAvatarUrl = channel?.avatarUrl ?: AvatarCache.get(ownerUrl),
                    viewCount = -1,
                    durationSeconds = -1,
                    uploadedText = relativeTime(published),
                    isLive = false,
                ),
                runCatching { Instant.parse(published) }.getOrDefault(Instant.EPOCH),
            )
        }
        return ItemsPage(out, json.optString("nextPageToken").ifEmpty { null })
    }

    // --- HTTP --------------------------------------------------------------------------------

    private suspend fun get(path: String, vararg params: Pair<String, String?>): JSONObject =
        send("GET", path, null, *params)

    private suspend fun send(method: String, path: String, body: JSONObject?, vararg params: Pair<String, String?>): JSONObject {
        val url = "$BASE/$path".toHttpUrl().newBuilder().apply {
            params.forEach { (k, v) -> if (v != null) addQueryParameter(k, v) }
        }.build()
        suspend fun call(token: String): Pair<Int, String> = withContext(Dispatchers.IO) {
            val requestBody = when {
                body != null -> body.toString().toRequestBody("application/json".toMediaType())
                method == "POST" -> ByteArray(0).toRequestBody(null)
                else -> null
            }
            val request = Request.Builder().url(url).header("Authorization", "Bearer $token").method(method, requestBody).build()
            client.newCall(request).execute().use { it.code to it.body.string() }
        }
        var (code, text) = call(account.accessToken())
        if (code == 401) {
            val refreshed = call(account.accessToken(forceRefresh = true))
            code = refreshed.first
            text = refreshed.second
        }
        if (code !in 200..299) throw YoutubeApiException(code, errorMessage(code, text))
        return if (text.isBlank()) JSONObject() else JSONObject(text)
    }

    private fun errorMessage(code: Int, text: String): String {
        val error = runCatching { JSONObject(text).getJSONObject("error") }.getOrNull()
        val reason = error?.optJSONArray("errors")?.optJSONObject(0)?.optString("reason").orEmpty()
        return when (reason) {
            "quotaExceeded" -> tr("Today's YouTube API quota is used up. It resets at midnight Pacific time.")
            "accessNotConfigured", "SERVICE_DISABLED" -> "YouTube Data API v3 isn't enabled in your Google Cloud project (see SETUP.md)."
            "subscriptionDuplicate" -> tr("Already subscribed.")
            "playlistItemsNotAccessible", "playlistNotFound" -> tr("That playlist can't be opened.")
            else -> error?.optString("message")?.ifEmpty { null } ?: "YouTube answered $code"
        }
    }

    companion object {
        private const val BASE = "https://www.googleapis.com/youtube/v3"
    }
}

private fun JSONObject.thumbnail(): String? {
    val thumbs = optJSONObject("thumbnails") ?: return null
    for (key in listOf("maxres", "standard", "high", "medium", "default")) {
        thumbs.optJSONObject(key)?.optString("url")?.takeIf { it.isNotEmpty() }?.let { return it }
    }
    return null
}

private inline fun JSONArray?.forEachObject(block: (JSONObject) -> Unit) {
    if (this == null) return
    for (i in 0 until length()) optJSONObject(i)?.let(block)
}

/** "3 hours ago" from an ISO time. */
internal fun relativeTime(iso: String?): String? {
    val then = runCatching { Instant.parse(iso) }.getOrNull() ?: return null
    val seconds = Duration.between(then, Instant.now()).seconds.coerceAtLeast(0)
    fun plural(n: Long, unit: String) = "$n $unit${if (n == 1L) "" else "s"} ago"
    return when {
        seconds < 60 -> "just now"
        seconds < 3600 -> plural(seconds / 60, "minute")
        seconds < 86_400 -> plural(seconds / 3600, "hour")
        seconds < 7 * 86_400 -> plural(seconds / 86_400, "day")
        seconds < 30 * 86_400 -> plural(seconds / (7 * 86_400), "week")
        seconds < 365 * 86_400 -> plural(seconds / (30 * 86_400), "month")
        else -> plural(seconds / (365 * 86_400), "year")
    }
}
