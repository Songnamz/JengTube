package xyz.jeng.jengtube.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.DefaultDashChunkSource
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleExtractor
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeOtfDashManifestCreator
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubePostLiveStreamDvrDashManifestCreator
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeProgressiveDashManifestCreator
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import xyz.jeng.jengtube.extractor.DownloaderImpl
import java.io.ByteArrayInputStream

class PlaybackBuildException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Turns a [StreamInfo] into a Media3 [MediaSource], following NewPipe's PlaybackResolver:
 * YouTube progressive streams are wrapped in generated DASH manifests and fetched through
 * [YoutubeHttpDataSource], which adds the headers/parameters YouTube expects.
 *
 * Must be called off the main thread: the OTF manifest creator makes a network request.
 */
object MediaSourceBuilder {
    private const val LIVE_EDGE_GAP_MS = 10_000L

    private fun ytFactory(range: Boolean, rn: Boolean) =
        YoutubeHttpDataSource.Factory()
            .setRangeParameterEnabled(range)
            .setRnParameterEnabled(rn)

    private val ytDash by lazy {
        val ds = ytFactory(range = true, rn = true)
        DashMediaSource.Factory(DefaultDashChunkSource.Factory(ds), ds)
    }
    private val ytProgressive by lazy { ProgressiveMediaSource.Factory(ytFactory(range = false, rn = true)) }
    private val ytHls by lazy { HlsMediaSource.Factory(ytFactory(range = false, rn = false)) }
    private val genericHttp by lazy {
        DefaultHttpDataSource.Factory()
            .setUserAgent(DownloaderImpl.USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
    }
    private val subtitleParsers by lazy { DefaultSubtitleParserFactory() }

    fun build(
        info: StreamInfo,
        video: VideoStream?,
        audio: AudioStream?,
        captions: List<CaptionOption>,
        metadata: MediaMetadata,
    ): MediaSource {
        if (info.streamType == StreamType.LIVE_STREAM || info.streamType == StreamType.AUDIO_LIVE_STREAM) {
            return buildLive(info, metadata)
        }

        val sources = mutableListOf<MediaSource>()
        if (video != null) sources += youtubeSource(video, info, metadata)
        if (audio != null && (video == null || video.isVideoOnly)) sources += youtubeSource(audio, info, metadata)
        if (sources.isEmpty()) throw PlaybackBuildException("No playable video or audio stream found")

        captions.forEachIndexed { index, caption -> subtitleSource(caption, index)?.let { sources += it } }

        return if (sources.size == 1) sources.first()
        else MergingMediaSource(true, *sources.toTypedArray())
    }

    private fun item(uri: String, metadata: MediaMetadata, cacheKey: String) =
        MediaItem.Builder()
            .setUri(Uri.parse(uri))
            .setMediaId(cacheKey)
            .setCustomCacheKey(cacheKey)
            .setMediaMetadata(metadata)
            .build()

    private fun cacheKey(info: StreamInfo, stream: Stream) = "${info.id} ${stream.id} ${stream.format?.name}"

    private fun youtubeSource(stream: Stream, info: StreamInfo, metadata: MediaMetadata): MediaSource {
        val key = cacheKey(info, stream)
        val content = stream.content
        return when (stream.deliveryMethod) {
            DeliveryMethod.PROGRESSIVE_HTTP -> {
                val separate = (stream is VideoStream && stream.isVideoOnly) || stream is AudioStream
                val itag = stream.itagItem
                if (info.streamType == StreamType.POST_LIVE_STREAM && itag != null) {
                    val manifest = YoutubePostLiveStreamDvrDashManifestCreator.fromPostLiveStreamDvrStreamingUrl(
                        content, itag, itag.targetDurationSec, info.duration
                    )
                    ytDash.createMediaSource(parseDash(manifest, stream), item(content, metadata, key))
                } else if (separate && itag != null) {
                    try {
                        val manifest = YoutubeProgressiveDashManifestCreator.fromProgressiveStreamingUrl(
                            content, itag, info.duration
                        )
                        ytDash.createMediaSource(parseDash(manifest, stream), item(content, metadata, key))
                    } catch (e: Exception) {
                        ytProgressive.createMediaSource(item(content, metadata, key))
                    }
                } else {
                    ytProgressive.createMediaSource(item(content, metadata, key))
                }
            }
            DeliveryMethod.DASH -> {
                val itag = stream.itagItem ?: throw PlaybackBuildException("OTF stream without itag info")
                val manifest = if (info.streamType == StreamType.POST_LIVE_STREAM) {
                    YoutubePostLiveStreamDvrDashManifestCreator.fromPostLiveStreamDvrStreamingUrl(
                        content, itag, itag.targetDurationSec, info.duration
                    )
                } else {
                    YoutubeOtfDashManifestCreator.fromOtfStreamingUrl(content, itag, info.duration)
                }
                ytDash.createMediaSource(parseDash(manifest, stream), item(content, metadata, key))
            }
            DeliveryMethod.HLS -> ytHls.createMediaSource(item(content, metadata, key))
            else -> throw PlaybackBuildException("Unsupported delivery method ${stream.deliveryMethod}")
        }
    }

    private fun parseDash(manifest: String, stream: Stream): DashManifest =
        DashManifestParser().parse(
            Uri.parse(stream.manifestUrl.orEmpty()),
            ByteArrayInputStream(manifest.toByteArray(Charsets.UTF_8)),
        )

    private fun buildLive(info: StreamInfo, metadata: MediaMetadata): MediaSource {
        val liveConfig = MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(LIVE_EDGE_GAP_MS).build()
        fun liveItem(url: String) = MediaItem.Builder()
            .setUri(Uri.parse(url))
            .setMediaId(info.id)
            .setMediaMetadata(metadata)
            .setLiveConfiguration(liveConfig)
            .build()

        val hls = info.hlsUrl
        if (!hls.isNullOrEmpty()) {
            return HlsMediaSource.Factory(genericHttp).setAllowChunklessPreparation(true)
                .createMediaSource(liveItem(hls))
        }
        val dash = info.dashMpdUrl
        if (!dash.isNullOrEmpty()) {
            return DashMediaSource.Factory(DefaultDashChunkSource.Factory(genericHttp), genericHttp)
                .createMediaSource(liveItem(dash))
        }
        throw PlaybackBuildException("Live stream without HLS or DASH manifest")
    }

    /** Same approach as Media3's DefaultMediaSourceFactory: parse captions while extracting. */
    private fun subtitleSource(caption: CaptionOption, index: Int): MediaSource? {
        val mime = caption.stream.format?.mimeType ?: return null
        val format = Format.Builder()
            .setId("caption:$index")
            .setSampleMimeType(mime)
            .setLanguage(caption.languageTag)
            .setLabel(caption.label)
            .setRoleFlags(if (caption.autoGenerated) C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND else C.ROLE_FLAG_CAPTION)
            .build()
        if (!subtitleParsers.supportsFormat(format)) return null
        val extractors = ExtractorsFactory {
            arrayOf<Extractor>(SubtitleExtractor(subtitleParsers.create(format), format))
        }
        return ProgressiveMediaSource.Factory(genericHttp, extractors)
            .createMediaSource(MediaItem.fromUri(caption.stream.content))
    }
}
