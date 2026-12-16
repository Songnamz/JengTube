package xyz.jeng.jengtube.data

import com.grack.nanojson.JsonWriter
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeSearchExtractor
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import xyz.jeng.jengtube.i18n.tr

enum class SearchType(val protoValue: Int) { VIDEOS(1), CHANNELS(2), PLAYLISTS(3) }
enum class SearchDuration(val protoValue: Int) { ANY(0), UNDER_4(1), FROM_4_TO_20(3), OVER_20(2) }
enum class SearchUploadDate(val protoValue: Int) { ANY(0), HOUR(1), TODAY(2), WEEK(3), MONTH(4), YEAR(5) }
enum class SearchSort(val protoValue: Int) { RELEVANCE(0), UPLOAD_DATE(2), VIEWS(3), RATING(1) }

/** YouTube's search filters (the "Filters" sheet on youtube.com). */
data class SearchFilters(
    val type: SearchType = SearchType.VIDEOS,
    val duration: SearchDuration = SearchDuration.ANY,
    val uploadDate: SearchUploadDate = SearchUploadDate.ANY,
    val sort: SearchSort = SearchSort.RELEVANCE,
) {
    /** Duration and upload date only apply to videos. */
    val effective get() = if (type == SearchType.VIDEOS) this else copy(duration = SearchDuration.ANY, uploadDate = SearchUploadDate.ANY)

    val activeCount get() = effective.let {
        listOf(it.type != SearchType.VIDEOS, it.duration != SearchDuration.ANY, it.uploadDate != SearchUploadDate.ANY, it.sort != SearchSort.RELEVANCE)
            .count { b -> b }
    }

    /**
     * The "sp" parameter YouTube uses for these filters: a small protobuf message, base64.
     * Field 1 = sort; field 2 = {1: upload date, 2: type, 3: duration}; field 30 = 1 (as NewPipe sends).
     */
    fun toParam(): String {
        val f = effective
        val inner = mutableListOf<Byte>()
        fun field(list: MutableList<Byte>, number: Int, value: Int) {
            if (value == 0) return
            list += (number shl 3).toByte()
            list += value.toByte()
        }
        field(inner, 1, f.uploadDate.protoValue)
        field(inner, 2, f.type.protoValue)
        field(inner, 3, f.duration.protoValue)
        val out = mutableListOf<Byte>()
        field(out, 1, f.sort.protoValue)
        if (inner.isNotEmpty()) {
            out += 0x12.toByte()
            out += inner.size.toByte()
            out += inner
        }
        out += listOf<Byte>(0xF0.toByte(), 0x01, 0x01)
        return android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
    }
}

/** One search result: a video, a channel or a playlist. */
sealed interface SearchResult {
    val key: String

    data class Video(val item: VideoItem) : SearchResult {
        override val key get() = "v-" + item.id
    }

    data class Channel(
        val url: String,
        val name: String,
        val avatarUrl: String?,
        val subscriberCount: Long,
        val videoCount: Long,
        val description: String?,
    ) : SearchResult {
        override val key get() = "c-$url"
    }

    data class Playlist(
        val id: String,
        val url: String,
        val title: String,
        val thumbnailUrl: String?,
        val channelName: String?,
        val videoCount: Long,
    ) : SearchResult {
        override val key get() = "p-$id"

        /** YouTube's endless automatic playlists. They have no page of their own: they just play. */
        val isMix get() = isMixId(id)

        /** The video a mix starts with. */
        val seedVideoId get() = mixSeed(id, url)
    }
}

fun isMixId(playlistId: String) = playlistId.startsWith("RD")

private val VIDEO_IN_URL = Regex("[?&]v=([\\w-]{11})(?![\\w-])")
private val VIDEO_IN_MIX_ID = Regex("^RD(?:MM|EM|AMVM)?([\\w-]{11})$")

/** The video a mix is made from: named in its link, or at the end of its id. */
fun mixSeed(id: String, url: String? = null): String? =
    (url?.let { VIDEO_IN_URL.find(it) } ?: VIDEO_IN_MIX_ID.find(id))?.groupValues?.get(1)

/** The mix YouTube makes from a video. */
fun mixOf(video: VideoItem) = SearchResult.Playlist(
    id = "RD" + video.id,
    url = watchUrl(video.id) + "&list=RD" + video.id,
    title = tr("Mix - %s", video.title),
    thumbnailUrl = video.thumbnailUrl,
    channelName = video.channelName.ifBlank { null }?.let { tr("%s and more", it) },
    videoCount = -1,
)

fun InfoItem.toPlaylistOrNull(): SearchResult.Playlist? {
    val item = this as? PlaylistInfoItem ?: return null
    val id = Regex("[?&]list=([^&]+)").find(item.url.orEmpty())?.groupValues?.get(1) ?: return null
    return SearchResult.Playlist(id, item.url, item.name.orEmpty(), item.thumbnails.best(), item.uploaderName, item.streamCount)
}

fun List<InfoItem>.toPlaylists(): List<SearchResult.Playlist> = mapNotNull { it.toPlaylistOrNull() }.distinctBy { it.id }

data class SearchPage(val results: List<SearchResult>, val nextPage: Page?, val correctedQuery: String? = null)

fun List<InfoItem>.toSearchResults(): List<SearchResult> = mapNotNull { item ->
    when (item) {
        is ChannelInfoItem -> {
            val avatar = item.thumbnails.best(240)
            AvatarCache.put(item.url, avatar)
            SearchResult.Channel(item.url, item.name.orEmpty(), avatar, item.subscriberCount, item.streamCount, item.description)
        }
        is PlaylistInfoItem -> item.toPlaylistOrNull()
        else -> item.toVideoItemOrNull()?.let { SearchResult.Video(it) }
    }
}.distinctBy { it.key }

/**
 * NewPipe's YouTube search with YouTube's own filter parameter instead of NewPipe's fixed one.
 * Only the first request differs; later pages continue from YouTube's token, which keeps the filters.
 */
internal class FilteredSearchExtractor(
    service: StreamingService,
    handler: SearchQueryHandler,
    private val param: String,
) : YoutubeSearchExtractor(service, handler) {
    override fun onFetchPage(downloader: Downloader) {
        val localization = extractorLocalization
        val body = JsonWriter.string(
            YoutubeParsingHelper.prepareDesktopJsonBuilder(localization, extractorContentCountry)
                .value("query", searchString)
                .value("params", param)
                .done()
        ).toByteArray(Charsets.UTF_8)
        val data = YoutubeParsingHelper.getJsonPostResponse("search", body, localization)
        YoutubeSearchExtractor::class.java.getDeclaredField("initialData").apply { isAccessible = true }.set(this, data)
    }
}
