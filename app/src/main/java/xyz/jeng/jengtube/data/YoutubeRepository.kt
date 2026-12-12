package xyz.jeng.jengtube.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfo

data class FeedPage(val items: List<VideoItem>, val nextPage: Page?, val correctedQuery: String? = null)

data class HomeCategory(val kioskId: String, val label: String)

/** All network access to YouTube goes through NewPipeExtractor here. Every call runs on IO. */
class YoutubeRepository {
    private val service get() = ServiceList.YouTube

    val homeCategories = listOf(
        HomeCategory("trending_music", "Music"),
        HomeCategory("trending_gaming", "Gaming"),
        HomeCategory("trending_movies_and_shows", "Movies & shows"),
        HomeCategory("trending_podcasts_episodes", "Podcasts"),
        HomeCategory("live", "Live"),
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

    suspend fun searchMore(query: String, page: Page): FeedPage = withContext(Dispatchers.IO) {
        val more = SearchInfo.getMoreItems(service, searchQuery(query), page)
        FeedPage(more.items.toVideoItems(), more.nextPage)
    }

    suspend fun suggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        if (query.isBlank()) emptyList() else service.suggestionExtractor.suggestionList(query)
    }

    suspend fun kiosk(kioskId: String): FeedPage = withContext(Dispatchers.IO) {
        val extractor = service.kioskList.getExtractorById(kioskId, null)
        extractor.fetchPage()
        val info = KioskInfo.getInfo(extractor)
        FeedPage(info.relatedItems.toVideoItems(), info.nextPage)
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
}
