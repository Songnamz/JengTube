package xyz.jeng.jengtube.data

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Small hand-made answers in the shape YouTube uses for a channel's Home and Posts tabs. */
class ChannelPagesParserTest {
    private val parser = ChannelPagesParser(0, null)

    private fun json(text: String): JsonObject = JsonParser.`object`().from(text)

    private fun tab(path: String, content: String = "{}") =
        """{"tabRenderer": {"endpoint": {"commandMetadata": {"webCommandMetadata": {"url": "/@x/$path"}}}, "content": $content}}"""

    private fun page(vararg tabs: String) =
        json("""{"contents": {"twoColumnBrowseResultsRenderer": {"tabs": [${tabs.joinToString()}]}}}""")

    private fun section(vararg rows: String) =
        """{"sectionListRenderer": {"contents": [${rows.joinToString { """{"itemSectionRenderer": {"contents": [$it]}}""" }}]}}"""

    private val playlistLockup = """{"lockupViewModel": {
        "contentType": "LOCKUP_CONTENT_TYPE_PLAYLIST", "contentId": "PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf",
        "contentImage": {"collectionThumbnailViewModel": {"primaryThumbnail": {"thumbnailViewModel": {
            "image": {"sources": [{"url": "https://i.ytimg.com/a.jpg", "width": 320, "height": 180}]},
            "overlays": [{"thumbnailOverlayBadgeViewModel": {"thumbnailBadges": [{"thumbnailBadgeViewModel": {"text": "12 videos"}}]}}]}}}},
        "metadata": {"lockupMetadataViewModel": {"title": {"content": "Best songs"}}}}}"""

    private val shortLockup = """{"shortsLockupViewModel": {
        "onTap": {"innertubeCommand": {"reelWatchEndpoint": {"videoId": "jNQXAC9IVRw"}}},
        "overlayMetadata": {"primaryText": {"content": "A short"}, "secondaryText": {"content": "1.2K views"}},
        "thumbnailViewModel": {"thumbnailViewModel": {"image": {"sources": [{"url": "https://i.ytimg.com/s.jpg", "width": 405, "height": 720}]}}}}}"""

    @Test
    fun homeRows() {
        val shelves = parser.home(
            page(
                tab(
                    "featured",
                    section(
                        """{"channelVideoPlayerRenderer": {"videoId": "dQw4w9WgXcQ", "title": {"runs": [{"text": "Trailer"}]},
                            "viewCountText": {"simpleText": "1,234 views"}}}""",
                        """{"shelfRenderer": {"title": {"runs": [{"text": "Albums"}]},
                            "endpoint": {"browseEndpoint": {"browseId": "VLPLabc"}},
                            "content": {"horizontalListRenderer": {"items": [$playlistLockup]}}}}""",
                        """{"reelShelfRenderer": {"title": {"runs": [{"text": "Shorts"}]}, "items": [$shortLockup]}}""",
                        """{"somethingNewRenderer": {}}""",
                    ),
                ),
                tab("videos"),
            )
        )
        assertEquals(listOf("", "Albums", "Shorts"), shelves.map { it.title })
        assertTrue(shelves[0].featured)
        assertEquals("Trailer", shelves[0].videos.single().title)
        assertEquals(1234L, shelves[0].videos.single().viewCount)
        val album = shelves[1].playlists.single()
        assertEquals("Best songs", album.title)
        assertEquals("PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf", album.id)
        assertEquals(12L, album.videoCount)
        assertFalse(album.isMix)
        assertEquals("PLabc", shelves[1].playlistId)
        assertEquals("jNQXAC9IVRw", shelves[2].shorts.single().id)
        assertEquals(1200L, shelves[2].shorts.single().viewCount)
    }

    private fun post(id: String, attachment: String = "{}") = """{"backstagePostThreadRenderer": {"post": {"backstagePostRenderer": {
        "postId": "$id", "authorText": {"runs": [{"text": "Someone"}]}, "contentText": {"runs": [{"text": "Hello "}, {"text": "there"}]},
        "publishedTimeText": {"runs": [{"text": "2 days ago"}]}, "voteCount": {"simpleText": "5.1K"},
        "actionButtons": {"commentActionButtonsRenderer": {"replyButton": {"buttonRenderer": {"text": {"simpleText": "84"}}}}},
        "backstageAttachment": $attachment}}}}"""

    private fun more(token: String) =
        """{"continuationItemRenderer": {"continuationEndpoint": {"continuationCommand": {"token": "$token"}}}}"""

    @Test
    fun posts() {
        val image = """{"backstageImageRenderer": {"image": {"thumbnails": [{"url": "https://yt3.ggpht.com/i", "width": 640, "height": 640}]}}}"""
        val first = parser.posts(
            page(
                tab("videos"),
                tab(
                    "posts",
                    section(
                        listOf(
                            post("1", image),
                            post("2", """{"postMultiImageRenderer": {"images": [$image, $image]}}"""),
                            post("3", """{"pollRenderer": {"choices": [{"text": {"runs": [{"text": "Yes"}]}}, {"text": {"runs": [{"text": "No"}]}}], "totalVotes": {"simpleText": "10 votes"}}}"""),
                            more("NEXT"),
                        ).joinToString(),
                    ),
                ),
            )
        )
        assertEquals(listOf("1", "2", "3"), first.posts.map { it.id })
        assertEquals("NEXT", first.continuation)
        val post = first.posts[0]
        assertEquals("Hello there", post.text)
        assertEquals("Someone", post.author)
        assertEquals("5.1K", post.likes)
        assertEquals("84", post.comments)
        assertEquals(1, post.images.size)
        assertEquals(2, first.posts[1].images.size)
        assertEquals(listOf("Yes", "No"), first.posts[2].pollChoices)

        val last = parser.posts(
            json("""{"onResponseReceivedEndpoints": [{"appendContinuationItemsAction": {"continuationItems": [${post("4")}]}}]}""")
        )
        assertEquals("4", last.posts.single().id)
        assertEquals(null, last.continuation)
    }

    @Test
    fun homeAndPostsOnlyWhenTheChannelHasThem() {
        fun kinds(response: JsonObject?) = ChannelPagesParser.tabsOf(emptyList(), response).map { it.kind }
        assertEquals(listOf(ChannelTabKind.HOME, ChannelTabKind.POSTS), kinds(page(tab("featured"), tab("videos"), tab("posts"))))
        assertEquals(emptyList<ChannelTabKind>(), kinds(page(tab("videos"))))
        assertEquals(listOf(ChannelTabKind.HOME, ChannelTabKind.POSTS), kinds(null))
    }
}
