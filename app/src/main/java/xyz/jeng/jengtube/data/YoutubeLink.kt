package xyz.jeng.jengtube.data

import java.net.URI

/** What a YouTube link opens in JengTube. */
sealed interface YoutubeLink {
    data class Video(val url: String) : YoutubeLink
    data class Channel(val url: String) : YoutubeLink
    data class Playlist(val id: String) : YoutubeLink

    companion object {
        private val HOSTS = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com")

        /** Null for links that are none of these (YouTube's home page, other sites). */
        fun of(url: String): YoutubeLink? {
            // A video inside a playlist (watch?v=…&list=…) opens the video.
            if (videoIdOf(url) != null) return Video(url)
            val uri = runCatching { URI(url) }.getOrNull() ?: return null
            if (uri.host?.lowercase() !in HOSTS) return null
            // Raw: channel handles can be in Thai, percent-encoded in the link.
            val path = uri.rawPath.orEmpty().split('/').filter { it.isNotEmpty() }
            val first = path.firstOrNull() ?: return null
            return when {
                first == "playlist" -> uri.rawQuery.orEmpty().split('&')
                    .firstOrNull { it.startsWith("list=") }?.removePrefix("list=")
                    ?.takeIf { it.isNotEmpty() }?.let { Playlist(it) }
                first.length > 1 && first.startsWith("@") -> Channel("https://www.youtube.com/$first")
                first in setOf("channel", "c", "user") && path.size > 1 -> Channel("https://www.youtube.com/$first/${path[1]}")
                else -> null
            }
        }
    }
}
