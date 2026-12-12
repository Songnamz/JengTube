package xyz.jeng.jengtube.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import xyz.jeng.jengtube.account.GoogleAccount

/**
 * Fills in channel pictures that a feed came without (mixes in "For you", some trending lists).
 * Signed in: one YouTube Data API request per 50 channels. Signed out: each channel's page,
 * a few at a time. Results are saved on the phone, so each channel is looked up once.
 */
class AvatarResolver(private val repo: YoutubeRepository, private val account: GoogleAccount) {

    suspend fun fill(items: List<VideoItem>): List<VideoItem> {
        val missing = items.filter { it.channelAvatarUrl == null && it.channelUrl != null }
            .mapNotNull { it.channelUrl }
            .distinct()
            .filter { AvatarCache.get(it) == null }
        if (missing.isNotEmpty()) {
            if (account.isSignedIn) {
                val ids = missing.mapNotNull { channelId(it) }
                runCatching { account.api.channelAvatars(ids) }.getOrNull()?.forEach { (id, avatar) ->
                    AvatarCache.put("https://www.youtube.com/channel/$id", avatar)
                }
            }
            val stillMissing = missing.filter { AvatarCache.get(it) == null }.take(MAX_PAGE_LOOKUPS)
            if (stillMissing.isNotEmpty()) {
                coroutineScope {
                    val limit = Semaphore(6)
                    stillMissing.map { url -> async { limit.withPermit { runCatching { repo.channelAvatar(url) } } } }.awaitAll()
                }
            }
            withContext(Dispatchers.IO) { AvatarCache.save() }
        }
        return items.map { item ->
            if (item.channelAvatarUrl != null) item else item.copy(channelAvatarUrl = AvatarCache.get(item.channelUrl))
        }
    }

    private fun channelId(url: String): String? =
        url.substringAfter("/channel/", "").substringBefore('/').substringBefore('?').takeIf { it.startsWith("UC") }

    private companion object {
        const val MAX_PAGE_LOOKUPS = 40
    }
}
