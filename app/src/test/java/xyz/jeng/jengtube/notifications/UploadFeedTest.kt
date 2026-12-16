package xyz.jeng.jengtube.notifications

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class UploadFeedTest {
    @Test
    fun readsYoutubesFeed() {
        val uploads = UploadFeed.parse(
            """<?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns:yt="http://www.youtube.com/xml/schemas/2015" xmlns:media="http://search.yahoo.com/mrss/" xmlns="http://www.w3.org/2005/Atom">
             <title>Videos</title>
             <published>2021-10-13T07:10:08+00:00</published>
             <entry>
              <id>yt:video:YSLgx38227U</id>
              <yt:videoId>YSLgx38227U</yt:videoId>
              <title>Cats &amp; dogs</title>
              <published>2026-12-11T18:41:49+00:00</published>
              <updated>2026-12-14T21:51:29+00:00</updated>
              <media:group>
               <media:title>Other title</media:title>
               <media:thumbnail url="https://i2.ytimg.com/vi/YSLgx38227U/hqdefault.jpg" width="480" height="360"/>
              </media:group>
             </entry>
             <entry><title>No id or date</title></entry>
            </feed>"""
        )
        assertEquals(
            listOf(
                UploadFeed.Upload(
                    "YSLgx38227U", "Cats & dogs", "https://i2.ytimg.com/vi/YSLgx38227U/hqdefault.jpg",
                    Instant.parse("2026-12-11T18:41:49Z").toEpochMilli(),
                )
            ),
            uploads,
        )
    }
}
