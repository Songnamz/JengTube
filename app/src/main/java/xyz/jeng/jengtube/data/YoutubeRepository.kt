package xyz.jeng.jengtube.data

import xyz.jeng.jengtube.i18n.tr

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.comments.CommentsInfo
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import androidx.core.text.HtmlCompat

data class FeedPage(val items: List<VideoItem>, val nextPage: Page?, val correctedQuery: String? = null)

data class HomeCategory(val kioskId: String, val label: String)

data class CommentItem(
    val id: String,
    val author: String,
    val authorAvatarUrl: String?,
    val authorUrl: String?,
    val text: String,
    val likeCount: Int,
    val published: String?,
    val replyCount: Int,
    val repliesPage: Page?,
    val pinned: Boolean,
    val hearted: Boolean,
    val byUploader: Boolean,
)

data class CommentsPage(
    val items: List<CommentItem>,
    val nextPage: Page?,
    /** -1 when YouTube doesn't say. */
    val count: Int = -1,
    val disabled: Boolean = false,
)

/** All network access to YouTube goes through NewPipeExtractor here. Every call runs on IO. */
class YoutubeRepository {
    companion object {
        const val FOR_YOU = "for_you"

        /** Search used when a chart list is empty or unavailable in this country. */
        private val KIOSK_SEARCH = mapOf(
            "trending_music" to "new music video",
            "trending_gaming" to "gaming",
            "trending_movies_and_shows" to "official trailer",
            "trending_podcasts_episodes" to "podcast full episode",
            "live" to "live now",
        )
    }

    private val service get() = ServiceList.YouTube

    val homeCategories = listOf(
        HomeCategory(FOR_YOU, tr("For you")),
        HomeCategory("trending_music", tr("Music")),
        HomeCategory("trending_gaming", tr("Gaming")),
        HomeCategory("trending_movies_and_shows", tr("Movies & shows")),
        HomeCategory("trending_podcasts_episodes", tr("Podcasts")),
        HomeCategory("live", tr("Live")),
    )

    private fun searchQuery(query: String) =
        service.searchQHFactory.fromQuery(query, listOf(YoutubeSearchQueryHandlerFactory.VIDEOS), "")

    suspend fun search(query: String): FeedPage = withContext(Dispatchers.IO) {
        val info = SearchInfo.getInfo(service, searchQuery(query))
        FeedPage(
            items = info.relatedItems.toVideoItems(),
            nextPage = info.nextPage,
            correctedQuery = info.searchSuggestion?.takeIf { info.isCorrectedSearch },
        )
    }

    private fun filteredQuery(query: String, filters: SearchFilters) = service.searchQHFactory.fromQuery(
        query,
        listOf(
            when (filters.type) {
                SearchType.VIDEOS -> YoutubeSearchQueryHandlerFactory.VIDEOS
                SearchType.CHANNELS -> YoutubeSearchQueryHandlerFactory.CHANNELS
                SearchType.PLAYLISTS -> YoutubeSearchQueryHandlerFactory.PLAYLISTS
            }
        ),
        "",
    )

    /** Search with YouTube's filters (type, duration, upload date, sort). */
    suspend fun search(query: String, filters: SearchFilters): SearchPage = withContext(Dispatchers.IO) {
        val handler = filteredQuery(query, filters)
        val extractor = FilteredSearchExtractor(service, handler, filters.toParam())
        extractor.fetchPage()
        val info = SearchInfo.getInfo(extractor)
        SearchPage(
            results = info.relatedItems.toSearchResults(),
            nextPage = info.nextPage,
            correctedQuery = info.searchSuggestion?.takeIf { info.isCorrectedSearch },
        )
    }

    suspend fun searchMore(query: String, filters: SearchFilters, page: Page): SearchPage = withContext(Dispatchers.IO) {
        val more = SearchInfo.getMoreItems(service, filteredQuery(query, filters), page)
        SearchPage(more.items.toSearchResults(), more.nextPage)
    }

    /** A public playlist's videos (no sign-in needed). */
    suspend fun playlist(id: String): List<VideoItem> = withContext(Dispatchers.IO) {
        val url = "https://www.youtube.com/playlist?list=$id"
        val info = PlaylistInfo.getInfo(service, url)
        val items = info.relatedItems.toVideoItems().toMutableList()
        var next = info.nextPage
        while (next != null && items.size < 500) {
            val more = PlaylistInfo.getMoreItems(service, url, next)
            items += more.items.toVideoItems()
            next = more.nextPage
        }
        items.distinctBy { it.id }
    }

    suspend fun searchMore(query: String, page: Page): FeedPage = withContext(Dispatchers.IO) {
        val more = SearchInfo.getMoreItems(service, searchQuery(query), page)
        FeedPage(more.items.toVideoItems(), more.nextPage)
    }

    data class ChannelPage(
        val id: String,
        val url: String,
        val name: String,
        val avatarUrl: String?,
        val bannerUrl: String?,
        val subscriberCount: Long,
        val description: String,
        val videos: List<VideoItem>,
        val videosTab: org.schabi.newpipe.extractor.linkhandler.ListLinkHandler?,
        val nextPage: Page?,
    )

    /** Just a channel's profile picture. */
    suspend fun channelAvatar(url: String): String? = withContext(Dispatchers.IO) {
        org.schabi.newpipe.extractor.channel.ChannelInfo.getInfo(service, url).avatars.best(240)
            ?.also { AvatarCache.put(url, it) }
    }

    /** A channel's header and its newest videos (the Videos tab: no Shorts, no lives). */
    suspend fun channel(url: String): ChannelPage = withContext(Dispatchers.IO) {
        val info = org.schabi.newpipe.extractor.channel.ChannelInfo.getInfo(service, url)
        val avatar = info.avatars.best(240)
        AvatarCache.put(info.url, avatar)
        AvatarCache.put(url, avatar)
        val tab = info.tabs.firstOrNull {
            it.contentFilters.contains(org.schabi.newpipe.extractor.channel.tabs.ChannelTabs.VIDEOS)
        }
        val tabInfo = tab?.let {
            runCatching { org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo.getInfo(service, it) }.getOrNull()
        }
        ChannelPage(
            id = info.id,
            url = info.url,
            name = info.name.orEmpty(),
            avatarUrl = avatar,
            bannerUrl = info.banners.best(),
            subscriberCount = info.subscriberCount,
            description = info.description.orEmpty(),
            videos = tabInfo?.relatedItems.orEmpty().toVideoItems().withChannel(info.name.orEmpty(), info.url, avatar),
            videosTab = tab,
            nextPage = tabInfo?.nextPage,
        )
    }

    suspend fun channelMore(page: ChannelPage, next: Page): FeedPage = withContext(Dispatchers.IO) {
        val tab = page.videosTab ?: return@withContext FeedPage(emptyList(), null)
        val more = org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo.getMoreItems(service, tab, next)
        FeedPage(more.items.toVideoItems().withChannel(page.name, page.url, page.avatarUrl), more.nextPage)
    }

    private fun List<VideoItem>.withChannel(name: String, url: String, avatar: String?) = map {
        it.copy(
            channelName = it.channelName.ifEmpty { name },
            channelUrl = it.channelUrl ?: url,
            channelAvatarUrl = it.channelAvatarUrl ?: avatar,
        )
    }

    suspend fun suggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        if (query.isBlank()) emptyList() else service.suggestionExtractor.suggestionList(query)
    }

    /**
     * A Home category. YouTube's chart lists don't exist in every country (Thailand gets empty
     * Music / Movies lists and an error for Podcasts): then try the US list, then a search.
     */
    suspend fun kiosk(kioskId: String): FeedPage = withContext(Dispatchers.IO) {
        var firstError: Exception? = null
        for (country in listOf(null, "US")) {
            try {
                val page = fetchKiosk(kioskId, forceCountry = country)
                if (page.items.isNotEmpty()) return@withContext page
            } catch (e: Exception) {
                if (firstError == null) firstError = e
            }
        }
        val query = KIOSK_SEARCH[kioskId]
        if (query != null) {
            val page = runCatching { search(query) }.getOrNull()
            if (page != null && page.items.isNotEmpty()) return@withContext page
        }
        throw firstError ?: IllegalStateException("YouTube has nothing in this list right now")
    }

    private fun fetchKiosk(kioskId: String, forceCountry: String?): FeedPage {
        val list = service.kioskList
        if (forceCountry != null) list.forceContentCountry(ContentCountry(forceCountry))
        val extractor = list.getExtractorById(kioskId, null)
        extractor.fetchPage()
        val info = KioskInfo.getInfo(extractor)
        return FeedPage(info.relatedItems.toVideoItems(), info.nextPage)
    }

    /**
     * YouTube's auto-generated mix for a video (list=RD<id>). It comes from a different endpoint
     * than playback, so it usually works even when the video itself can't be extracted.
     * The first item is normally the video itself.
     */
    suspend fun mix(videoId: String): List<VideoItem> = withContext(Dispatchers.IO) {
        PlaylistInfo.getInfo(service, "https://www.youtube.com/watch?v=$videoId&list=RD$videoId").relatedItems.toVideoItems()
    }

    suspend fun streamInfo(url: String): StreamInfo = withContext(Dispatchers.IO) {
        StreamInfo.getInfo(service, url)
    }

    /** First page of a video's comments (top comments first, like YouTube). */
    suspend fun comments(videoUrl: String): CommentsPage = withContext(Dispatchers.IO) {
        val info = CommentsInfo.getInfo(service, videoUrl)
        CommentsPage(
            items = info.relatedItems.map { it.toComment() },
            nextPage = info.nextPage,
            count = info.commentsCount,
            disabled = info.isCommentsDisabled,
        )
    }

    /** More comments, or a comment's replies (pass its [CommentItem.repliesPage]). */
    suspend fun moreComments(videoUrl: String, page: Page): CommentsPage = withContext(Dispatchers.IO) {
        val more = CommentsInfo.getMoreItems(service, videoUrl, page)
        CommentsPage(more.items.map { it.toComment() }, more.nextPage)
    }

    private fun CommentsInfoItem.toComment() = CommentItem(
        id = commentId.orEmpty(),
        author = uploaderName.orEmpty(),
        authorAvatarUrl = uploaderAvatars.best(96),
        authorUrl = uploaderUrl,
        text = commentText?.let { d ->
            if (d.type() == Description.Type.HTML) {
                HtmlCompat.fromHtml(d.content(), HtmlCompat.FROM_HTML_MODE_LEGACY).toString().trim()
            } else {
                d.content().orEmpty()
            }
        }.orEmpty(),
        likeCount = likeCount,
        published = textualUploadDate,
        replyCount = replyCount,
        repliesPage = replies,
        pinned = isPinned,
        hearted = isHeartedByUploader,
        byUploader = isChannelOwner,
    )
}
