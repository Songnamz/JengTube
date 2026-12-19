package xyz.jeng.jengtube.data

import xyz.jeng.jengtube.i18n.tr

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.grack.nanojson.JsonObject
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.YoutubeChannelHelper
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeChannelExtractor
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
        const val THAI_HITS = "thai_hits"

        /**
         * Searches behind "Thai Hits" (YouTube has no Thai music chart in the app's lists): the
         * most-viewed Thai songs of this month and of this year, pop and luk thung.
         */
        private val THAI_HITS_SEARCHES = listOf(
            "เพลงไทย" to SearchUploadDate.MONTH,
            "เพลงใหม่ MV" to SearchUploadDate.MONTH,
            "เพลงลูกทุ่ง" to SearchUploadDate.MONTH,
            "เพลงฮิต" to SearchUploadDate.YEAR,
            "เพลงไทย MV" to SearchUploadDate.YEAR,
            "เพลงลูกทุ่ง" to SearchUploadDate.YEAR,
        )

        private val THAI_LETTERS = Regex("[\u0E00-\u0E7F]")

        /** How long a video's fetched streams are reused. YouTube's links last about 6 hours. */
        private const val STREAM_INFO_TTL_MS = 60 * 60 * 1000L

        /** How NewPipeExtractor marks a page of live chat. */
        private const val LIVE_CHAT_PAGE = "live_chat"

        /** The same for a channel's posts. */
        private const val POSTS_PAGE = "posts"

        /** What YouTube's website asks for to open these tabs of a channel. */
        private const val HOME_TAB = "EghmZWF0dXJlZPIGBAoCMgA%3D"
        private const val POSTS_TAB = "EgVwb3N0c_IGBAoCSgA%3D"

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
        HomeCategory(THAI_HITS, tr("Thai Hits")),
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

    /** A playlist, album or mix (no sign-in needed), with its first videos. */
    data class PlaylistPage(
        val id: String,
        val title: String,
        val channelName: String?,
        val channelUrl: String?,
        val thumbnailUrl: String?,
        /** -1 when unknown or endless. */
        val videoCount: Long,
        val description: String,
        val videos: List<VideoItem>,
        val nextPage: Page?,
    )

    /** Mixes are only found through a video: [seedId], or the one in the mix's id. */
    private fun playlistUrl(id: String, seedId: String?): String {
        val seed = if (isMixId(id)) seedId ?: mixSeed(id) else null
        return if (seed != null) "${watchUrl(seed)}&list=$id" else "https://www.youtube.com/playlist?list=$id"
    }

    suspend fun playlistPage(id: String, seedId: String? = null): PlaylistPage = withContext(Dispatchers.IO) {
        val info = PlaylistInfo.getInfo(service, playlistUrl(id, seedId))
        PlaylistPage(
            id = id,
            title = info.name.orEmpty(),
            channelName = info.uploaderName?.ifBlank { null },
            channelUrl = info.uploaderUrl?.ifBlank { null },
            thumbnailUrl = info.thumbnails.best(),
            videoCount = info.streamCount.coerceAtLeast(-1),
            description = info.description?.plainText().orEmpty(),
            videos = info.relatedItems.toAnyVideoItems(),
            nextPage = info.nextPage,
        )
    }

    suspend fun playlistMore(id: String, seedId: String?, page: Page): FeedPage = withContext(Dispatchers.IO) {
        val more = PlaylistInfo.getMoreItems(service, playlistUrl(id, seedId), page)
        FeedPage(more.items.toAnyVideoItems(), more.nextPage)
    }

    private fun Description.plainText(): String =
        if (type() == Description.Type.HTML) {
            HtmlCompat.fromHtml(content().orEmpty(), HtmlCompat.FROM_HTML_MODE_LEGACY).toString().trim()
        } else {
            content().orEmpty()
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
        val tabs: List<ChannelTab>,
    )

    /** Just a channel's profile picture. */
    suspend fun channelAvatar(url: String): String? = withContext(Dispatchers.IO) {
        org.schabi.newpipe.extractor.channel.ChannelInfo.getInfo(service, url).avatars.best(240)
            ?.also { AvatarCache.put(url, it) }
    }

    /** A channel's header and which tabs it has. What's in them is loaded with [channelTab]. */
    suspend fun channel(url: String): ChannelPage = withContext(Dispatchers.IO) {
        val extractor = service.getChannelExtractor(url)
        extractor.fetchPage()
        val info = org.schabi.newpipe.extractor.channel.ChannelInfo.getInfo(extractor)
        val avatar = info.avatars.best(240)
        AvatarCache.put(info.url, avatar)
        AvatarCache.put(url, avatar)
        // NewPipeExtractor doesn't list Home and Posts, but the answer it just got does.
        val response = runCatching {
            YoutubeChannelExtractor::class.java.getDeclaredField("jsonResponse").apply { isAccessible = true }
                .get(extractor) as? JsonObject
        }.getOrNull()
        ChannelPage(
            id = info.id,
            url = info.url,
            name = info.name.orEmpty(),
            avatarUrl = avatar,
            bannerUrl = info.banners.best(),
            subscriberCount = info.subscriberCount,
            description = info.description.orEmpty(),
            tabs = ChannelPagesParser.tabsOf(info.tabs, response),
        )
    }

    /** What's in a channel's tab: the first page, or [next]. */
    suspend fun channelTab(page: ChannelPage, tab: ChannelTab, next: Page? = null): ChannelTabPage = withContext(Dispatchers.IO) {
        when (tab.kind) {
            ChannelTabKind.HOME -> ChannelTabPage(
                shelves = channelParser().home(channelResponse(page.id, HOME_TAB)).map { shelf ->
                    shelf.copy(videos = shelf.videos.withChannel(page), shorts = shelf.shorts.withChannel(page))
                },
            )
            ChannelTabKind.POSTS -> {
                val answer = channelParser().posts(
                    if (next == null) channelResponse(page.id, POSTS_TAB) else browseContinuation(next.id)
                )
                ChannelTabPage(posts = answer.posts, nextPage = answer.continuation?.let { Page(POSTS_PAGE, it) })
            }
            else -> {
                val handler = tab.handler ?: return@withContext ChannelTabPage()
                val items: List<InfoItem>
                val more: Page?
                if (next == null) {
                    val info = org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo.getInfo(service, handler)
                    items = info.relatedItems
                    more = info.nextPage
                } else {
                    val info = org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo.getMoreItems(service, handler, next)
                    items = info.items
                    more = info.nextPage
                }
                val videos = if (tab.kind == ChannelTabKind.SHORTS) items.toAnyVideoItems() else items.toVideoItems()
                ChannelTabPage(videos = videos.withChannel(page), playlists = items.toPlaylists(), nextPage = more)
            }
        }
    }

    private fun channelParser(): ChannelPagesParser {
        val localization = org.schabi.newpipe.extractor.NewPipe.getPreferredLocalization()
        return ChannelPagesParser(service.serviceId, runCatching { service.getTimeAgoParser(localization) }.getOrNull())
    }

    private fun channelResponse(channelId: String, params: String): JsonObject = YoutubeChannelHelper.getChannelResponse(
        channelId, params,
        org.schabi.newpipe.extractor.NewPipe.getPreferredLocalization(),
        org.schabi.newpipe.extractor.NewPipe.getPreferredContentCountry(),
    ).jsonResponse

    private fun browseContinuation(token: String): JsonObject {
        val localization = org.schabi.newpipe.extractor.NewPipe.getPreferredLocalization()
        val country = org.schabi.newpipe.extractor.NewPipe.getPreferredContentCountry()
        val body = com.grack.nanojson.JsonWriter.string(
            YoutubeParsingHelper.prepareDesktopJsonBuilder(localization, country).value("continuation", token).done()
        ).toByteArray(Charsets.UTF_8)
        return YoutubeParsingHelper.getJsonPostResponse("browse", body, localization)
    }

    /**
     * A channel's newest videos, each with when it came out (epoch ms; null when YouTube doesn't say),
     * for channel-group feeds. Needs no Google account.
     */
    suspend fun channelLatest(url: String): List<Pair<VideoItem, Long?>> = withContext(Dispatchers.IO) {
        val info = org.schabi.newpipe.extractor.channel.ChannelInfo.getInfo(service, url)
        val avatar = info.avatars.best(240)
        AvatarCache.put(info.url, avatar)
        AvatarCache.put(url, avatar)
        val tab = info.tabs.firstOrNull {
            it.contentFilters.contains(org.schabi.newpipe.extractor.channel.tabs.ChannelTabs.VIDEOS)
        } ?: return@withContext emptyList()
        val tabInfo = org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo.getInfo(service, tab)
        tabInfo.relatedItems.mapNotNull { item ->
            val video = item.toVideoItemOrNull() ?: return@mapNotNull null
            val date = (item as? org.schabi.newpipe.extractor.stream.StreamInfoItem)?.uploadDate
                ?.offsetDateTime()?.toInstant()?.toEpochMilli()
            video.copy(
                channelName = video.channelName.ifEmpty { info.name.orEmpty() },
                channelUrl = video.channelUrl ?: info.url,
                channelAvatarUrl = video.channelAvatarUrl ?: avatar,
            ) to date
        }
    }

    private fun List<VideoItem>.withChannel(page: ChannelPage) = map {
        it.copy(
            channelName = it.channelName.ifEmpty { page.name },
            channelUrl = it.channelUrl ?: page.url,
            channelAvatarUrl = it.channelAvatarUrl ?: page.avatarUrl,
        )
    }

    suspend fun suggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        if (query.isBlank()) emptyList() else service.suggestionExtractor.suggestionList(query)
    }

    /**
     * Popular Thai songs: the most-viewed song-length Thai videos of this month, then of this year,
     * most views first. Medleys, live streams and shorts are left out.
     */
    suspend fun thaiHits(): List<VideoItem> = withContext(Dispatchers.IO) {
        val pages = THAI_HITS_SEARCHES.map { (query, date) ->
            async {
                runCatching {
                    search(query, SearchFilters(uploadDate = date, sort = SearchSort.VIEWS)).results
                        .filterIsInstance<SearchResult.Video>()
                        .map { it.item }
                        .filter { !it.isLive && it.durationSeconds in 100..600 && THAI_LETTERS.containsMatchIn(it.title + it.channelName) }
                }
            }
        }.map { it.await() }
        val found = pages.mapNotNull { it.getOrNull() }
        if (found.isEmpty()) throw pages.first().exceptionOrNull() ?: IllegalStateException("No Thai hits right now")
        val (month, year) = found.withIndex().partition { (i, _) -> THAI_HITS_SEARCHES[i].second == SearchUploadDate.MONTH }
        val recent = month.flatMap { it.value }.distinctBy { it.id }.sortedByDescending { it.viewCount }
        val ids = recent.map { it.id }.toHashSet()
        val older = year.flatMap { it.value }.distinctBy { it.id }.filter { it.id !in ids }.sortedByDescending { it.viewCount }
        // Two of this month's for each of this year's, so new hits stay near the top.
        val mixed = ArrayList<VideoItem>(recent.size + older.size)
        val r = recent.iterator(); val o = older.iterator()
        while (r.hasNext() || o.hasNext()) {
            repeat(2) { if (r.hasNext()) mixed += r.next() }
            if (o.hasNext()) mixed += o.next()
        }
        mixed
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

    /**
     * A video's streams and details. Kept for [STREAM_INFO_TTL_MS] (stream links stay valid for
     * hours), so the next video, which is prefetched while the current one plays, opens at once.
     * [fresh]: skip the saved copy (after a 403, a retry, or for downloads).
     * A request already on its way is shared rather than made twice.
     */
    suspend fun streamInfo(url: String, fresh: Boolean = false): StreamInfo {
        val key = videoIdOf(url) ?: return withContext(Dispatchers.IO) { StreamInfo.getInfo(service, url) }
        if (!fresh) {
            synchronized(streamCache) { streamCache[key] }
                ?.takeIf { System.currentTimeMillis() - it.second < STREAM_INFO_TTL_MS }
                ?.let { return it.first }
        }
        val request = synchronized(streamCache) {
            inFlight[key]?.takeIf { !fresh && it.isActive } ?: prefetchScope.async {
                StreamInfo.getInfo(service, url).also { info ->
                    synchronized(streamCache) { streamCache[key] = info to System.currentTimeMillis() }
                }
            }.also { inFlight[key] = it }
        }
        try {
            return request.await()
        } finally {
            synchronized(streamCache) { if (inFlight[key] === request && !request.isActive) inFlight.remove(key) }
        }
    }

    /** Starts fetching a video's details in the background, so opening it later is instant. */
    fun prefetchStreamInfo(url: String) {
        val key = videoIdOf(url) ?: return
        synchronized(streamCache) {
            val saved = streamCache[key]
            if (saved != null && System.currentTimeMillis() - saved.second < STREAM_INFO_TTL_MS / 2) return
            if (inFlight[key]?.isActive == true) return
        }
        prefetchScope.launch { runCatching { streamInfo(url) } }
    }

    private val prefetchScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    /** The last few videos' stream info, by video id, with when it was fetched. Most recent last. */
    private val streamCache = object : LinkedHashMap<String, Pair<StreamInfo, Long>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<StreamInfo, Long>>?) = size > 12
    }
    private val inFlight = HashMap<String, kotlinx.coroutines.Deferred<StreamInfo>>()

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

    /**
     * Where a live stream's chat starts: pass it to [moreComments], then each answer's next page.
     * Null when the stream has no chat. [retry]: ask YouTube again rather than use the saved details.
     */
    suspend fun liveChatStart(videoUrl: String, retry: Boolean = false): Page? {
        val saved = if (retry) null else try {
            streamInfo(videoUrl).liveChatContinuation
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null // Plays on the web player only: the chat can still be found below.
        }
        val token = saved ?: videoIdOf(videoUrl)?.let { liveChatToken(it) } ?: return null
        return Page(LIVE_CHAT_PAGE, token)
    }

    /** The chat of a stream that is live right now (null for normal videos and past streams). */
    suspend fun liveChatToken(videoId: String): String? = withContext(Dispatchers.IO) {
        val localization = org.schabi.newpipe.extractor.NewPipe.getPreferredLocalization()
        val country = org.schabi.newpipe.extractor.NewPipe.getPreferredContentCountry()
        val body = com.grack.nanojson.JsonWriter.string(
            YoutubeParsingHelper.prepareDesktopJsonBuilder(localization, country).value("videoId", videoId).done()
        ).toByteArray(Charsets.UTF_8)
        val chat = YoutubeParsingHelper.getJsonPostResponse("next", body, localization)
            .getObject("contents").getObject("twoColumnWatchNextResults")
            .getObject("conversationBar").getObject("liveChatRenderer")
        if (chat.getBoolean("isReplay", false)) return@withContext null
        chat.getArray("continuations").getObject(0)
            .getObject("reloadContinuationData").getString("continuation")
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
