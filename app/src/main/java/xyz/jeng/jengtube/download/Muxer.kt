package xyz.jeng.jengtube.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/** Puts a video-only MP4 (H.264) and an M4A (AAC) together into one MP4, without re-encoding. */
object Muxer {
    private class Input(val extractor: MediaExtractor, val outTrack: Int) {
        var done = false
    }

    fun merge(video: File, audio: File, out: File) {
        out.delete()
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val inputs = mutableListOf<Input>()
        try {
            for ((file, prefix) in listOf(video to "video/", audio to "audio/")) {
                val extractor = MediaExtractor()
                extractor.setDataSource(file.absolutePath)
                val track = (0 until extractor.trackCount).firstOrNull {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith(prefix)
                } ?: throw IllegalStateException("No $prefix track in the downloaded file")
                extractor.selectTrack(track)
                inputs += Input(extractor, muxer.addTrack(extractor.getTrackFormat(track)))
            }
            muxer.start()
            val buffer = ByteBuffer.allocate(4 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            // Write in time order, taking the next sample from whichever input is behind.
            while (true) {
                val next = inputs.filter { !it.done }.minByOrNull { it.extractor.sampleTime } ?: break
                val size = next.extractor.readSampleData(buffer, 0)
                if (size < 0) {
                    next.done = true
                    continue
                }
                info.offset = 0
                info.size = size
                info.presentationTimeUs = next.extractor.sampleTime
                info.flags = if (next.extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                muxer.writeSampleData(next.outTrack, buffer, info)
                if (!next.extractor.advance()) next.done = true
            }
            muxer.stop()
        } finally {
            runCatching { muxer.release() }
            inputs.forEach { runCatching { it.extractor.release() } }
        }
    }
}
