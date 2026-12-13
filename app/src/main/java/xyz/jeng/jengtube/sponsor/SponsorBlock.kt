package xyz.jeng.jengtube.sponsor

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.json.JSONArray
import java.security.MessageDigest

/** A part of a video that SponsorBlock users marked (a sponsor read, an intro, ...). */
data class SkipSegment(val category: String, val startMs: Long, val endMs: Long, val uuid: String)

data class SponsorCategory(val key: String, val label: String, val color: Long, val skipByDefault: Boolean)

/**
 * Segments from the SponsorBlock community database (sponsor.ajay.app). Uses the private
 * lookup: only the first 4 characters of the video ID's SHA-256 are sent, never the ID itself.
 */
class SponsorBlock(private val client: OkHttpClient) {
    companion object {
        private const val API = "https://sponsor.ajay.app/api/skipSegments/"

        val CATEGORIES = listOf(
            SponsorCategory("sponsor", "Sponsor", 0xFF00D400, true),
            SponsorCategory("selfpromo", "Unpaid / self promotion", 0xFFFFFF00, true),
            SponsorCategory("interaction", "Interaction reminder (subscribe)", 0xFFCC00FF, true),
            SponsorCategory("intro", "Intro / intermission", 0xFF00FFFF, false),
            SponsorCategory("outro", "Endcards / credits", 0xFF0202ED, false),
            SponsorCategory("preview", "Preview / recap", 0xFF008FD6, false),
            SponsorCategory("music_offtopic", "Non-music part of a music video", 0xFFFF9900, false),
            SponsorCategory("filler", "Filler tangent / jokes", 0xFF7300FF, false),
        )

        val DEFAULT_SKIP: Set<String> = CATEGORIES.filter { it.skipByDefault }.map { it.key }.toSet()

        fun category(key: String) = CATEGORIES.firstOrNull { it.key == key }
    }

    suspend fun segments(videoId: String): List<SkipSegment> = withContext(Dispatchers.IO) {
        val hash = MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray())
            .joinToString("") { "%02x".format(it) }
        val categories = JSONArray(CATEGORIES.map { it.key }).toString()
        val url = (API + hash.take(4)).toHttpUrl().newBuilder()
            .addQueryParameter("categories", categories)
            .addQueryParameter("actionTypes", "[\"skip\"]")
            .build()
        client.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { response ->
            if (response.code == 404) return@withContext emptyList() // no segments for any video with this prefix
            if (!response.isSuccessful) throw IllegalStateException("SponsorBlock HTTP ${response.code}")
            val videos = JSONArray(response.body.string())
            for (i in 0 until videos.length()) {
                val video = videos.getJSONObject(i)
                if (video.optString("videoID") != videoId) continue
                val list = video.getJSONArray("segments")
                return@withContext (0 until list.length()).mapNotNull { j ->
                    val s = list.getJSONObject(j)
                    val range = s.getJSONArray("segment")
                    val start = (range.getDouble(0) * 1000).toLong()
                    val end = (range.getDouble(1) * 1000).toLong()
                    if (end <= start) null
                    else SkipSegment(s.optString("category"), start, end, s.optString("UUID"))
                }.sortedBy { it.startMs }
            }
            emptyList()
        }
    }
}
