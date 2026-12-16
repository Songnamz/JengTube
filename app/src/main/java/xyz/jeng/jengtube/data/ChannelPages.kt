package xyz.jeng.jengtube.data

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.InfoItemExtractor
import org.schabi.newpipe.extractor.MultiInfoItemsCollector
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.localization.TimeAgoParser
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeMixOrPlaylistLockupInfoItemExtractor
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubePlaylistInfoItemExtractor
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeReelInfoItemExtractor
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamInfoItemExtractor
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamInfoItemLockupExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.utils.Utils

/** The tabs of a channel's page, in the order they're shown. */
enum class ChannelTabKind(val label: String, internal val extractorName: String? = null) {
    HOME("Home"),
    VIDEOS("Videos", ChannelTabs.VIDEOS),
    SHORTS("Shorts", ChannelTabs.SHORTS),
    LIVE("Live", ChannelTabs.LIVESTREAMS),
    RELEASES("Releases", ChannelTabs.ALBUMS),
    PODCASTS("Podcasts", ChannelTabs.PODCASTS),
    PLAYLISTS("Playlists", ChannelTabs.PLAYLISTS),
    POSTS("Posts"),
}

/** [handler]: how NewPipeExtractor opens the tab; null for Home and Posts, which are read here. */
data class ChannelTab(val kind: ChannelTabKind, val handler: ListLinkHandler? = null)

/** What a tab holds: each kind fills in its own list. */
data class ChannelTabPage(
    val videos: List<VideoItem> = emptyList(),
    val playlists: List<SearchResult.Playlist> = emptyList(),
    val shelves: List<ChannelShelf> = emptyList(),
    val posts: List<ChannelPost> = emptyList(),
    val nextPage: Page? = null,
) {
    val isEmpty get() = videos.isEmpty() && playlists.isEmpty() && shelves.isEmpty() && posts.isEmpty()
}

/** One row of a channel's Home tab. */
data class ChannelShelf(
    val title: String,
    val videos: List<VideoItem> = emptyList(),
    val shorts: List<VideoItem> = emptyList(),
    val playlists: List<SearchResult.Playlist> = emptyList(),
    /** The playlist this row is taken from, if it is one. */
    val playlistId: String? = null,
    /** The single video at the top of the page. */
    val featured: Boolean = false,
)

data class ChannelPost(
    val id: String,
    val author: String,
    val authorAvatarUrl: String?,
    val text: String,
    val published: String?,
    val likes: String?,
    val comments: String?,
    val images: List<String> = emptyList(),
    val video: VideoItem? = null,
    val playlist: SearchResult.Playlist? = null,
    val pollChoices: List<String> = emptyList(),
    val pollVotes: String? = null,
    /** The post this one shares. */
    val shared: ChannelPost? = null,
)

/**
 * Reads the two channel tabs NewPipeExtractor leaves out, Home and Posts, from YouTube's answer.
 * Anything it doesn't recognise is skipped: YouTube adds new kinds of rows all the time.
 */
class ChannelPagesParser(serviceId: Int, private val timeAgo: TimeAgoParser?) {
    private val collector = MultiInfoItemsCollector(serviceId)

    data class Posts(val posts: List<ChannelPost>, val continuation: String?)

    fun home(response: JsonObject): List<ChannelShelf> {
        val content = openTab(response) ?: return emptyList()
        val sections = content.getObject("sectionListRenderer").getArray("contents").objects()
            .flatMap { section ->
                val items = section.getObject("itemSectionRenderer").getArray("contents").objects()
                items.ifEmpty { listOf(section) }
            }
        val rich = content.getObject("richGridRenderer").getArray("contents").objects()
            .map { it.getObject("richSectionRenderer").getObject("content") }
        return (sections + rich).mapNotNull(::shelf)
    }

    private fun shelf(row: JsonObject): ChannelShelf? = when {
        row.has("channelVideoPlayerRenderer") ->
            featured(row.getObject("channelVideoPlayerRenderer"))?.let { ChannelShelf("", videos = listOf(it), featured = true) }
        row.has("channelFeaturedContentRenderer") -> row.getObject("channelFeaturedContentRenderer").let { shelfOf(it, it.getArray("items")) }
        row.has("reelShelfRenderer") -> row.getObject("reelShelfRenderer").let { shelfOf(it, it.getArray("items")) }
        row.has("richShelfRenderer") -> row.getObject("richShelfRenderer").let { shelfOf(it, it.getArray("contents")) }
        row.has("shelfRenderer") -> row.getObject("shelfRenderer").let { shelf ->
            val content = shelf.getObject("content")
            val items = listOf("horizontalListRenderer", "expandedShelfContentsRenderer", "gridRenderer", "verticalListRenderer")
                .firstOrNull { content.has(it) }?.let { content.getObject(it).getArray("items") }
            shelfOf(shelf, items ?: JsonArray())
        }
        else -> null
    }

    private fun shelfOf(shelf: JsonObject, items: JsonArray): ChannelShelf? {
        val videos = mutableListOf<VideoItem>()
        val shorts = mutableListOf<VideoItem>()
        val playlists = mutableListOf<SearchResult.Playlist>()
        items.objects().forEach { raw ->
            val item = if (raw.has("richItemRenderer")) raw.getObject("richItemRenderer").getObject("content") else raw
            if (item.has("shortsLockupViewModel")) {
                short(item.getObject("shortsLockupViewModel"))?.let { shorts.add(it) }
                return@forEach
            }
            val info = info(item) ?: return@forEach
            if (info is StreamInfoItem) {
                info.toAnyVideoItem()?.let { if (info.isShort()) shorts.add(it) else videos.add(it) }
            } else {
                info.toPlaylistOrNull()?.let { playlists.add(it) }
            }
        }
        if (videos.isEmpty() && shorts.isEmpty() && playlists.isEmpty()) return null
        val browseId = listOf(
            shelf.getObject("endpoint"),
            shelf.getObject("title").getArray("runs").getObject(0).getObject("navigationEndpoint"),
        ).firstNotNullOfOrNull { it.getObject("browseEndpoint").getString("browseId") }
        return ChannelShelf(
            title = text(shelf, "title"),
            videos = videos.distinctBy { it.id },
            shorts = shorts.distinctBy { it.id },
            playlists = playlists.distinctBy { it.id },
            playlistId = browseId?.takeIf { it.startsWith("VL") }?.removePrefix("VL"),
        )
    }

    private fun featured(video: JsonObject): VideoItem? {
        val id = video.getString("videoId")?.takeIf { it.isNotEmpty() } ?: return null
        return VideoItem(
            url = watchUrl(id),
            id = id,
            title = text(video, "title"),
            thumbnailUrl = videoThumbnail(id),
            channelName = "",
            channelUrl = null,
            channelAvatarUrl = null,
            viewCount = text(video, "viewCountText").filter { it.isDigit() }.toLongOrNull() ?: -1,
            durationSeconds = -1,
            uploadedText = text(video, "publishedTimeText").ifEmpty { null },
            isLive = false,
        )
    }

    private fun short(lockup: JsonObject): VideoItem? {
        val id = lockup.getObject("onTap").getObject("innertubeCommand").getObject("reelWatchEndpoint").getString("videoId")
            ?.takeIf { it.isNotEmpty() } ?: return null
        val overlay = lockup.getObject("overlayMetadata")
        val views = overlay.getObject("secondaryText").getString("content")
        val image = if (lockup.has("thumbnail")) {
            lockup.getObject("thumbnail")
        } else {
            lockup.getObject("thumbnailViewModel").getObject("thumbnailViewModel").getObject("image")
        }
        return VideoItem(
            url = watchUrl(id),
            id = id,
            title = overlay.getObject("primaryText").getString("content").orEmpty(),
            thumbnailUrl = YoutubeParsingHelper.getImagesFromThumbnailsArray(image.getArray("sources")).best(1280) ?: videoThumbnail(id),
            channelName = "",
            channelUrl = null,
            channelAvatarUrl = null,
            viewCount = views?.let { runCatching { Utils.mixedNumberWordToLong(it) }.getOrNull() } ?: -1,
            durationSeconds = -1,
            uploadedText = null,
            isLive = false,
        )
    }

    /** A video or playlist in any of YouTube's shapes, read by NewPipeExtractor. */
    private fun info(item: JsonObject): InfoItem? {
        fun first(vararg keys: String): JsonObject? = keys.firstOrNull { item.has(it) }?.let { item.getObject(it) }
        val video = first("gridVideoRenderer", "videoRenderer", "compactVideoRenderer")
        val playlist = first("gridPlaylistRenderer", "playlistRenderer")
        val reel = first("reelItemRenderer")
        val lockup = first("lockupViewModel")
        val extractor: InfoItemExtractor = when {
            video != null -> YoutubeStreamInfoItemExtractor(video, timeAgo)
            playlist != null -> YoutubePlaylistInfoItemExtractor(playlist)
            reel != null -> YoutubeReelInfoItemExtractor(reel)
            lockup != null -> when (lockup.getString("contentType")) {
                "LOCKUP_CONTENT_TYPE_VIDEO" -> ChannelVideoLockup(lockup, timeAgo)
                "LOCKUP_CONTENT_TYPE_PLAYLIST", "LOCKUP_CONTENT_TYPE_PODCAST", "LOCKUP_CONTENT_TYPE_ALBUM" ->
                    YoutubeMixOrPlaylistLockupInfoItemExtractor(lockup)
                else -> return null
            }
            else -> return null
        }
        return runCatching { collector.extract(extractor) }.getOrNull()
    }

    /** Videos on a channel's page come without the channel's name, which shifts their other lines. */
    private class ChannelVideoLockup(lockup: JsonObject, timeAgo: TimeAgoParser?) : YoutubeStreamInfoItemLockupExtractor(lockup, timeAgo) {
        override fun isChannelOrCoursePlaylistLockupItem() = true
    }

    /** Posts of the tab's first page, or of a later one (the answer to a continuation). */
    fun posts(response: JsonObject): Posts {
        val posts = mutableListOf<ChannelPost>()
        var continuation: String? = null
        fun walk(node: Any?) {
            when (node) {
                is JsonArray -> node.forEach { walk(it) }
                is JsonObject -> when {
                    node.has("backstagePostThreadRenderer") ->
                        post(node.getObject("backstagePostThreadRenderer").getObject("post"))?.let { posts.add(it) }
                    node.has("continuationItemRenderer") ->
                        continuation = node.getObject("continuationItemRenderer").getObject("continuationEndpoint")
                            .getObject("continuationCommand").getString("token")
                    else -> node.values.forEach { walk(it) }
                }
            }
        }
        walk(openTab(response))
        walk(response.getArray("onResponseReceivedEndpoints"))
        walk(response.getArray("onResponseReceivedActions"))
        return Posts(posts.distinctBy { it.id }, continuation)
    }

    private fun post(holder: JsonObject): ChannelPost? {
        if (holder.has("sharedPostRenderer")) {
            val shared = holder.getObject("sharedPostRenderer")
            return ChannelPost(
                id = shared.getString("postId") ?: return null,
                author = text(shared, "displayName"),
                authorAvatarUrl = picture(shared.getObject("thumbnail"), 240),
                text = text(shared, "content"),
                published = text(shared, "publishedTimeText").ifEmpty { null },
                likes = null,
                comments = null,
                shared = post(shared.getObject("originalPost")),
            )
        }
        val post = holder.getObject("backstagePostRenderer")
        val id = post.getString("postId") ?: return null
        val attachment = post.getObject("backstageAttachment")
        val images = attachment.getObject("postMultiImageRenderer").getArray("images").objects() + attachment
        val poll = attachment.getObject(if (attachment.has("quizRenderer")) "quizRenderer" else "pollRenderer")
        val info = info(attachment)
        val replyButton = post.getObject("actionButtons").getObject("commentActionButtonsRenderer")
            .getObject("replyButton").getObject("buttonRenderer")
        return ChannelPost(
            id = id,
            author = text(post, "authorText"),
            authorAvatarUrl = picture(post.getObject("authorThumbnail"), 240),
            text = text(post, "contentText"),
            published = text(post, "publishedTimeText").ifEmpty { null },
            likes = text(post, "voteCount").ifEmpty { null },
            comments = text(replyButton, "text").ifEmpty { null },
            images = images.mapNotNull { picture(it.getObject("backstageImageRenderer").getObject("image"), 1280) },
            video = info?.toAnyVideoItem(),
            playlist = info?.toPlaylistOrNull(),
            pollChoices = poll.getArray("choices").objects().map { text(it, "text") }.filter { it.isNotEmpty() },
            pollVotes = text(poll, "totalVotes").ifEmpty { null },
        )
    }

    private fun picture(image: JsonObject, maxHeight: Int): String? =
        YoutubeParsingHelper.getImagesFromThumbnailsArray(image.getArray("thumbnails")).best(maxHeight)

    private fun text(json: JsonObject, key: String): String = YoutubeParsingHelper.getTextAtKey(json, key).orEmpty()

    companion object {
        private fun JsonArray.objects(): List<JsonObject> = filterIsInstance<JsonObject>()

        private fun tabs(response: JsonObject): List<JsonObject> =
            response.getObject("contents").getObject("twoColumnBrowseResultsRenderer").getArray("tabs").objects()
                .filter { it.has("tabRenderer") }.map { it.getObject("tabRenderer") }

        /** What's in the tab the answer is for: the others come empty. */
        private fun openTab(response: JsonObject): JsonObject? =
            tabs(response).map { it.getObject("content") }.firstOrNull { it.isNotEmpty() }

        /**
         * The tabs to show for a channel. [response]: the channel's page as YouTube sent it, which says
         * whether there's a Home and a Posts tab. Without it both are offered.
         */
        fun tabsOf(handlers: List<ListLinkHandler>, response: JsonObject?): List<ChannelTab> {
            val paths = response?.let { r ->
                tabs(r).map {
                    it.getObject("endpoint").getObject("commandMetadata").getObject("webCommandMetadata")
                        .getString("url").orEmpty().substringAfterLast('/')
                }
            }?.takeIf { it.isNotEmpty() }
            return ChannelTabKind.entries.mapNotNull { kind ->
                when (kind) {
                    ChannelTabKind.HOME -> ChannelTab(kind).takeIf { paths == null || "featured" in paths || "home" in paths }
                    ChannelTabKind.POSTS -> ChannelTab(kind).takeIf { paths == null || "posts" in paths || "community" in paths }
                    else -> handlers.firstOrNull { kind.extractorName in it.contentFilters }?.let { ChannelTab(kind, it) }
                }
            }
        }
    }
}
