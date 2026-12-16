package xyz.jeng.jengtube.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YoutubeLinkTest {
    private fun video(url: String) = assertEquals(YoutubeLink.Video(url), YoutubeLink.of(url))
    private fun channel(url: String, opens: String) = assertEquals(YoutubeLink.Channel(opens), YoutubeLink.of(url))

    @Test
    fun videos() {
        video("https://www.youtube.com/watch?v=jNQXAC9IVRw")
        video("https://m.youtube.com/watch?v=jNQXAC9IVRw&t=30s")
        video("https://youtu.be/jNQXAC9IVRw?si=abc")
        video("https://www.youtube.com/shorts/jNQXAC9IVRw")
    }

    @Test
    fun videoInsideAPlaylistPlaysInIt() {
        val id = "PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf"
        val list = "list=$id"
        assertEquals(
            YoutubeLink.Video("https://www.youtube.com/watch?v=jNQXAC9IVRw&t=30s", id),
            YoutubeLink.of("https://www.youtube.com/watch?v=jNQXAC9IVRw&$list&index=3&t=30s"),
        )
        assertEquals(YoutubeLink.Video("https://youtu.be/jNQXAC9IVRw", id), YoutubeLink.of("https://youtu.be/jNQXAC9IVRw?$list"))
    }

    @Test
    fun channels() {
        channel("https://www.youtube.com/@YouTube", "https://www.youtube.com/@YouTube")
        channel("https://m.youtube.com/@YouTube/videos?si=abc", "https://www.youtube.com/@YouTube")
        channel("https://www.youtube.com/channel/UCBR8-60-B28hp2BmDPdntcQ", "https://www.youtube.com/channel/UCBR8-60-B28hp2BmDPdntcQ")
        channel("https://youtube.com/c/YouTube/about", "https://www.youtube.com/c/YouTube")
        channel("https://www.youtube.com/@%E0%B9%84%E0%B8%97%E0%B8%A2", "https://www.youtube.com/@%E0%B9%84%E0%B8%97%E0%B8%A2")
    }

    @Test
    fun playlists() = assertEquals(
        YoutubeLink.Playlist("PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf"),
        YoutubeLink.of("https://www.youtube.com/playlist?si=abc&list=PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf"),
    )

    @Test
    fun anythingElseIsIgnored() {
        listOf(
            "https://www.youtube.com/", "https://www.youtube.com/feed/subscriptions", "https://www.youtube.com/playlist",
            "https://example.com/@someone", "not a link",
        ).forEach { assertNull(it, YoutubeLink.of(it)) }
    }
}
