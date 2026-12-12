package xyz.jeng.jengtube.data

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

data class FeedPage(val items: List<VideoItem>, val nextPage: Page?, val correctedQuery: String? = null)

data class HomeCategory(val kioskId: String, val label: String)

/** All network access to YouTube goes through NewPipeExtractor here. Every call runs on IO. */
class YoutubeRepository {
    companion object {
        const val FOR_YOU = "for_you"
    }

    private val service get() = ServiceList.YouTube

    val homeCategories = listOf(
        HomeCategory(FOR_YOU, "For you"),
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

    /** One page of Shorts for a search query (YouTube returns Shorts mixed with normal videos). */
    suspend fun shorts(query: String, page: Page? = null): FeedPage = withContext(Dispatchers.IO) {
        val q = searchQuery(query)
        val (items, next) = if (page == null) {
            SearchInfo.getInfo(service, q).let { it.relatedItems to it.nextPage }
        } else {
            SearchInfo.getMoreItems(service, q, page).let { it.items to it.nextPage }
        }
        FeedPage(items.mapNotNull { it.toShortItemOrNull() }.distinctBy { it.id }, next)
    }

    suspend fun suggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        if (query.isBlank()) emptyList() else service.suggestionExtractor.suggestionList(query)
    }

    suspend fun kiosk(kioskId: String): FeedPage = withContext(Dispatchers.IO) {
        try {
            fetchKiosk(kioskId, forceCountry = null)
        } catch (e: Exception) {
            // YouTube Charts (music) only covers some countries, Thailand not included:
            // fall back to the US chart instead of showing nothing.
            if (kioskId == "trending_music") fetchKiosk(kioskId, forceCountry = "US") else throw e
        }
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
}
