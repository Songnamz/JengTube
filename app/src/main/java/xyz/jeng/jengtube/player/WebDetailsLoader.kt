package xyz.jeng.jengtube.player

import kotlinx.coroutines.CancellationException
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.data.YoutubeRepository

/**
 * Title and "Up next" list for a video on the web player. Tries the normal video info first, then
 * YouTube's mix for the video, which usually still works when playback extraction doesn't, then a
 * search by title.
 */
class WebDetailsLoader(
    private val repo: YoutubeRepository,
    private val logError: (stage: String, error: Throwable) -> Unit,
) {
    /** [pageTitle] waits for the web page's own title (for videos opened from a link). */
    suspend fun load(videoId: String, url: String?, preview: VideoItem?, pageTitle: suspend () -> String?): VideoDetails? {
        try {
            url?.let { return repo.streamInfo(it).toDetails() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Fall back to the mix below.
        }
        return try {
            fromMix(videoId, preview, pageTitle)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logError("related", e)
            null
        }
    }

    private suspend fun isLiveNow(videoId: String): Boolean = try {
        repo.liveChatToken(videoId) != null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    private suspend fun fromMix(videoId: String, preview: VideoItem?, pageTitle: suspend () -> String?): VideoDetails {
        val mix = try {
            repo.mix(videoId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Some videos have no mix ("Could not get playlistData"): search by title instead.
            emptyList()
        }
        val self = mix.firstOrNull { it.id == videoId }
        val title = self?.title ?: preview?.title?.takeIf { it.isNotBlank() } ?: pageTitle()
        val related = mix.filterNot { it.id == videoId }.ifEmpty {
            if (title.isNullOrBlank()) {
                emptyList()
            } else {
                try {
                    repo.search(title).items.filterNot { it.id == videoId }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    logError("related", e)
                    emptyList()
                }
            }
        }
        return VideoDetails(
            title = title.orEmpty(),
            channelName = self?.channelName ?: preview?.channelName.orEmpty(),
            channelUrl = self?.channelUrl,
            channelAvatarUrl = self?.channelAvatarUrl ?: preview?.channelAvatarUrl,
            subscriberCount = -1,
            viewCount = self?.viewCount ?: preview?.viewCount ?: -1,
            likeCount = -1,
            uploadedText = self?.uploadedText ?: preview?.uploadedText,
            description = "",
            thumbnailUrl = self?.thumbnailUrl ?: preview?.thumbnailUrl,
            durationSeconds = self?.durationSeconds ?: preview?.durationSeconds ?: 0,
            // Live streams show their chat instead of comments. Opened from a link, only YouTube knows.
            isLive = preview?.isLive ?: isLiveNow(videoId),
            related = related,
        )
    }
}
