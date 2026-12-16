package xyz.jeng.jengtube.download

import xyz.jeng.jengtube.i18n.tr

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import xyz.jeng.jengtube.MainActivity
import xyz.jeng.jengtube.data.YoutubeRepository
import xyz.jeng.jengtube.data.db.DownloadDao
import xyz.jeng.jengtube.data.db.DownloadEntry
import xyz.jeng.jengtube.data.db.ErrorLogDao
import xyz.jeng.jengtube.data.db.ErrorLogEntry
import xyz.jeng.jengtube.data.videoIdOf
import xyz.jeng.jengtube.extractor.DownloaderImpl
import xyz.jeng.jengtube.player.NetworkStatus
import xyz.jeng.jengtube.player.isDroppedConnection
import java.io.File
import java.io.FileOutputStream

/** One choice in the Download sheet. [size] is in bytes, -1 if unknown. */
data class DownloadOption(val quality: String, val label: String, val size: Long)

/**
 * Saves videos on the phone, one at a time, in the app's own storage (removed with the app).
 * Video and audio come from YouTube separately (up to 1080p H.264 + AAC) and are merged into
 * one MP4; "Audio only" saves the M4A as it is. Interrupted downloads continue where they
 * stopped, also after the app was closed.
 */
class Downloads(
    private val context: Context,
    private val repo: YoutubeRepository,
    private val dao: DownloadDao,
    private val errorLog: ErrorLogDao,
) {
    companion object {
        const val AUDIO = "audio"
        private const val CHUNK = 4L * 1024 * 1024
        private const val CHANNEL = "downloads"
        const val NOTIFICATION_ID = 7301
        val QUALITIES = listOf("1080p", "720p", "480p", "360p", "240p", "144p")
        /** Waits between tries after the connection dropped (starting over whenever some data came in). */
        private val RETRY_DELAYS_MS = longArrayOf(2_000, 5_000, 15_000, 30_000, 60_000)
        /** Stop waiting for the internet to come back after this long. */
        private const val OFFLINE_WAIT_MS = 30 * 60_000L
        private val POST_BODY = byteArrayOf(0x78, 0)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<String>(Channel.UNLIMITED)
    private val client: OkHttpClient get() = DownloaderImpl.getInstance().client
    private var current: Pair<String, Job>? = null
    private val network by lazy { NetworkStatus(context) }

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running

    val all = dao.all()
    /** This video's downloads: the video one first, then the audio one. */
    fun observe(videoId: String) = dao.forVideo(videoId)

    private val dir: File
        get() = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir, "downloads").apply { mkdirs() }

    init {
        scope.launch { for (id in queue) runOne(id) }
        // Finish what was left when the app was closed.
        scope.launch {
            val left = dao.pending()
            if (left.isNotEmpty()) startService()
            left.forEach { queue.send(it.downloadId) }
        }
        // Audio saved by the first version sits in the app's storage: move it to Music.
        scope.launch {
            dao.all().first().filter { it.isDone && it.audioOnly && it.filePath?.startsWith("content://") == false }.forEach { e ->
                val file = File(e.filePath!!)
                if (file.exists()) publishAudio(file, e)?.let { dao.finish(e.downloadId, it, e.bytesTotal) }
            }
        }
    }

    /** Where a finished download is (a file, or a content:// link for audio in Music), if it is still there. */
    suspend fun localUri(videoId: String, preferAudio: Boolean = false): android.net.Uri? {
        val done = dao.listForVideo(videoId).filter { it.isDone }
        val ordered = if (preferAudio) done.sortedByDescending { it.audioOnly } else done
        for (entry in ordered) uriOf(entry)?.let { return it }
        return null
    }

    private suspend fun uriOf(entry: DownloadEntry): android.net.Uri? {
        val path = entry.filePath ?: return null
        return if (path.startsWith("content://")) {
            val uri = android.net.Uri.parse(path)
            val exists = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false }.getOrDefault(false)
            }
            uri.takeIf { exists }
        } else {
            File(path).takeIf { it.exists() }?.let { android.net.Uri.fromFile(it) }
        }
    }

    suspend fun entry(videoId: String) = dao.listForVideo(videoId).firstOrNull()

    /** What can be downloaded for this video, with sizes when the video info is at hand. */
    fun options(info: StreamInfo?): List<DownloadOption> {
        val audio = info?.let { bestAudio(it) }
        val audioSize = audio?.itagItem?.contentLength ?: -1L
        val video = if (info == null) {
            QUALITIES.map { DownloadOption(it, it, -1) }
        } else {
            QUALITIES.mapNotNull { q ->
                val stream = pickVideo(info, q.removeSuffix("p").toInt()) ?: return@mapNotNull null
                if (heightOf(stream) != q.removeSuffix("p").toInt()) return@mapNotNull null
                val size = stream.itagItem?.contentLength?.takeIf { it > 0 }
                    ?.let { if (stream.isVideoOnly && audioSize > 0) it + audioSize else it } ?: -1L
                DownloadOption(q, q, size)
            }
        }
        return video + DownloadOption(AUDIO, tr("Audio only"), audioSize)
    }

    fun enqueue(url: String, title: String, channelName: String, thumbnailUrl: String?, durationSeconds: Long, quality: String) {
        val videoId = videoIdOf(url) ?: return
        val id = DownloadEntry.idOf(videoId, quality == AUDIO)
        scope.launch {
            // Video and audio are separate downloads; a new video quality replaces the old video.
            val old = dao.get(id)
            if (old?.isActive == true && old.quality == quality) return@launch
            if (old != null) {
                cancelRunning(id)
                removeFiles(old)
            }
            dao.upsert(
                DownloadEntry(
                    downloadId = id, videoId = videoId, url = url, title = title, channelName = channelName,
                    thumbnailUrl = thumbnailUrl, durationSeconds = durationSeconds,
                    audioOnly = quality == AUDIO, quality = quality, status = DownloadEntry.QUEUED,
                    bytesDone = 0, bytesTotal = 0, filePath = null, error = null,
                    createdAt = System.currentTimeMillis(),
                )
            )
            startService()
            queue.send(id)
        }
    }

    fun retry(downloadId: String) {
        scope.launch {
            dao.status(downloadId, DownloadEntry.QUEUED)
            startService()
            queue.send(downloadId)
        }
    }

    /** Stops a download or deletes a saved file. */
    fun delete(downloadId: String) {
        scope.launch {
            cancelRunning(downloadId)
            dao.get(downloadId)?.let { removeFiles(it) }
            dao.delete(downloadId)
        }
    }

    private fun cancelRunning(downloadId: String) {
        current?.takeIf { it.first == downloadId }?.second?.cancel()
    }

    private fun filesOf(entry: DownloadEntry): List<File> {
        val v = entry.videoId
        val names = if (entry.audioOnly) listOf("$v.m4a", "$v.m4a.part")
        else listOf("$v.mp4", "$v.mp4.part", "$v.video.part", "$v.audio.part")
        return names.map { File(dir, it) }
    }

    private fun removeFiles(entry: DownloadEntry) {
        filesOf(entry).forEach { it.delete() }
        val path = entry.filePath
        if (path != null && path.startsWith("content://")) {
            runCatching { context.contentResolver.delete(android.net.Uri.parse(path), null, null) }
        }
    }

    private suspend fun runOne(downloadId: String) {
        val entry = dao.get(downloadId) ?: return
        if (entry.status != DownloadEntry.QUEUED && entry.status != DownloadEntry.DOWNLOADING) return
        _running.value = true
        val job = scope.launch {
            try {
                dao.status(downloadId, DownloadEntry.DOWNLOADING)
                notifyProgress(entry.title, 0f)
                val file = downloadWithRetries(entry)
                val size = file.length()
                val saved = if (entry.audioOnly) publishAudio(file, entry) ?: file.absolutePath else file.absolutePath
                dao.finish(downloadId, saved, size)
                notifyDone(entry.title)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val message = e.message ?: e.javaClass.simpleName
                dao.status(downloadId, DownloadEntry.FAILED, message)
                errorLog.insert(
                    ErrorLogEntry(
                        time = System.currentTimeMillis(), videoUrl = entry.url, stage = "download",
                        message = message, stackTrace = e.stackTraceToString(),
                    )
                )
                notifyFailed(entry.title)
            }
        }
        current = downloadId to job
        job.join()
        current = null
        if (dao.pending().isEmpty()) {
            _running.value = false
            context.stopService(Intent(context, DownloadService::class.java))
        }
    }

    /** Downloads [entry]; when the connection drops, waits for it and carries on where it stopped. */
    private suspend fun downloadWithRetries(entry: DownloadEntry): File {
        var info: StreamInfo? = null
        var linksRefreshed = false
        var failures = 0
        while (true) {
            val before = bytesOnDisk(entry)
            try {
                // Stream links expire after a few hours: always start with fresh ones. The same ones are
                // used after a dropped connection, so a partial file continues in the same format.
                val links = info ?: repo.streamInfo(entry.url, fresh = true).also { info = it }
                return download(entry, links)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ForbiddenException) {
                // The links went stale or were refused: start over once with fresh ones
                // (a fresh link can be another format, so the partial files can't be continued).
                if (linksRefreshed) throw e
                linksRefreshed = true
                info = null
                filesOf(entry).forEach { it.delete() }
            } catch (e: Exception) {
                if (!isDroppedConnection(e)) throw e
                if (bytesOnDisk(entry) > before) failures = 0
                if (failures >= RETRY_DELAYS_MS.size) throw e
                delay(RETRY_DELAYS_MS[failures++])
                if (!network.awaitUsable(OFFLINE_WAIT_MS)) throw e
            }
        }
    }

    private fun bytesOnDisk(entry: DownloadEntry) = filesOf(entry).sumOf { it.length() }

    private suspend fun download(entry: DownloadEntry, info: StreamInfo): File {
        if (info.duration <= 0 && info.streamType.name.contains("LIVE")) throw IllegalStateException(tr("Live streams can't be downloaded"))
        val audio = bestAudio(info) ?: throw IllegalStateException(tr("No downloadable audio for this video"))

        if (entry.audioOnly) {
            val out = File(dir, "${entry.videoId}.m4a")
            val part = File(dir, "${entry.videoId}.m4a.part")
            fetch(audio, part, entry.downloadId, 0, audio.itagItem?.contentLength ?: -1, -1)
            part.renameTo(out)
            return out
        }

        val height = entry.quality.removeSuffix("p").toIntOrNull() ?: 720
        val video = pickVideo(info, height) ?: throw IllegalStateException(tr("No downloadable video for this quality"))
        val out = File(dir, "${entry.videoId}.mp4")
        if (!video.isVideoOnly) {
            // Video and sound already in one file.
            val part = File(dir, "${entry.videoId}.video.part")
            fetch(video, part, entry.downloadId, 0, video.itagItem?.contentLength ?: -1, -1)
            part.renameTo(out)
            return out
        }
        val videoSize = video.itagItem?.contentLength ?: -1
        val audioSize = audio.itagItem?.contentLength ?: -1
        val total = if (videoSize > 0 && audioSize > 0) videoSize + audioSize else -1
        val videoPart = File(dir, "${entry.videoId}.video.part")
        val audioPart = File(dir, "${entry.videoId}.audio.part")
        val videoDone = fetch(video, videoPart, entry.downloadId, 0, videoSize, total)
        fetch(audio, audioPart, entry.downloadId, videoDone, audioSize, total)
        val merging = File(dir, "${entry.videoId}.mp4.part")
        notifyProgress(entry.title, -1f)
        withContext(Dispatchers.IO) { Muxer.merge(videoPart, audioPart, merging) }
        videoPart.delete()
        audioPart.delete()
        merging.renameTo(out)
        return out
    }

    /**
     * Audio goes to the phone's Music/JengTube folder, so music players and file managers see it
     * (Android 10+; older phones keep it in the app's storage). Returns the content:// link.
     */
    private fun publishAudio(file: File, entry: DownloadEntry): String? {
        if (Build.VERSION.SDK_INT < 29) return null
        val resolver = context.contentResolver
        val name = entry.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(120).ifEmpty { entry.videoId }
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Audio.Media.DISPLAY_NAME, "$name.m4a")
            put(android.provider.MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
            put(android.provider.MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/JengTube")
            put(android.provider.MediaStore.Audio.Media.TITLE, entry.title)
            put(android.provider.MediaStore.Audio.Media.ARTIST, entry.channelName)
            put(android.provider.MediaStore.Audio.Media.ALBUM, "JengTube")
            put(android.provider.MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
            resolver.update(uri, android.content.ContentValues().apply { put(android.provider.MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            file.delete()
            uri.toString()
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    /**
     * Downloads [stream] into [file] in 4 MB pieces (YouTube slows down single big requests),
     * continuing a partial file. Returns the bytes now in the file.
     */
    private suspend fun fetch(stream: Stream, file: File, downloadId: String, before: Long, size: Long, total: Long): Long {
        if (stream.deliveryMethod != DeliveryMethod.PROGRESSIVE_HTTP) throw IllegalStateException(tr("This stream can't be downloaded"))
        val url = stream.content
        var position = if (file.exists()) file.length() else 0L
        if (size > 0 && position >= size) return position
        var request = 0
        var lastUpdate = 0L
        FileOutputStream(file, true).use { out ->
            while (size <= 0 || position < size) {
                kotlin.coroutines.coroutineContext.ensureActive()
                val end = if (size > 0) minOf(position + CHUNK, size) - 1 else position + CHUNK - 1
                val builder = okhttp3.Request.Builder()
                    .url("$url&rn=${request++}&range=$position-$end")
                    .post(POST_BODY.toRequestBody())
                    // Same headers as the player (YoutubeHttpDataSource): YouTube refuses (403) links
                    // made for its visionOS client unless the request says it is that client.
                    .header(
                        "User-Agent",
                        if (YoutubeParsingHelper.isVisionOsStreamingUrl(url)) YoutubeParsingHelper.getVisionOsUserAgent(null)
                        else DownloaderImpl.USER_AGENT,
                    )
                    .header("Accept-Encoding", "identity")
                    .header("TE", "trailers")
                if (YoutubeParsingHelper.isWebStreamingUrl(url)) {
                    builder.header("Origin", "https://www.youtube.com").header("Referer", "https://www.youtube.com/")
                        .header("Sec-Fetch-Dest", "empty").header("Sec-Fetch-Mode", "cors").header("Sec-Fetch-Site", "cross-site")
                }
                val read = client.newCall(builder.build()).execute().use { response ->
                    if (response.code == 416) return@use 0L
                    if (response.code == 403) throw ForbiddenException()
                if (!response.isSuccessful) throw IllegalStateException("Download failed: HTTP ${response.code}")
                    var count = 0L
                    response.body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            kotlin.coroutines.coroutineContext.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            count += n
                            position += n
                            val now = System.currentTimeMillis()
                            if (now - lastUpdate > 700) {
                                lastUpdate = now
                                val done = before + position
                                dao.progress(downloadId, done, if (total > 0) total else size)
                                if (total > 0 || size > 0) notifyProgress(null, done.toFloat() / (if (total > 0) total else size))
                            }
                        }
                    }
                    count
                }
                if (read == 0L || (size <= 0 && read < CHUNK)) break
            }
        }
        dao.progress(downloadId, before + position, if (total > 0) total else position)
        return position
    }

    // ---- Stream choice ----

    private fun heightOf(stream: VideoStream): Int =
        Regex("(\\d+)p").find(stream.resolution.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
            ?: minOf(stream.height, stream.width).takeIf { it > 0 } ?: 0

    private fun isAvc(stream: VideoStream) =
        stream.format == MediaFormat.MPEG_4 && stream.codec.orEmpty().lowercase().let { it.isEmpty() || it.startsWith("avc") }

    /** Highest H.264 MP4 stream not above [height] (else the lowest), preferring 30 fps for size. */
    private fun pickVideo(info: StreamInfo, height: Int): VideoStream? {
        val usable = (info.videoOnlyStreams + info.videoStreams)
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && !it.content.isNullOrEmpty() && isAvc(it) && heightOf(it) > 0 }
        val fit = usable.filter { heightOf(it) <= height }
        val pool = fit.ifEmpty { usable.filter { h -> heightOf(h) == usable.minOfOrNull { heightOf(it) } } }
        return pool.sortedWith(
            compareByDescending<VideoStream> { heightOf(it) }.thenByDescending { it.fps }.thenBy { if (it.isVideoOnly) 0 else 1 }
        ).firstOrNull()
    }

    private fun bestAudio(info: StreamInfo): AudioStream? {
        val usable = info.audioStreams.filter {
            it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && !it.content.isNullOrEmpty() && it.format == MediaFormat.M4A
        }
        val original = usable.filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }.ifEmpty { usable }
        return original.maxByOrNull { it.averageBitrate }
    }

    // ---- Notification / service ----

    private fun startService() {
        try {
            ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
        } catch (e: Exception) {
            // Started from the background on a newer Android: the download still runs while the app is open.
        }
    }

    private var currentTitle = ""

    private fun manager() = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            manager().createNotificationChannel(
                NotificationChannel(CHANNEL, tr("Downloads"), NotificationManager.IMPORTANCE_LOW)
                    .apply { description = tr("Videos being saved on the phone") }
            )
        }
    }

    private fun openApp() = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** [progress] -1 = indeterminate (merging). */
    fun progressNotification(title: String? = null, progress: Float = 0f): android.app.Notification {
        ensureChannel()
        if (title != null) currentTitle = title
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(currentTitle.ifEmpty { tr("Downloading") })
            .setContentText(if (progress < 0) tr("Finishing…") else tr("Downloading · %d%%", (progress * 100).toInt()))
            .setProgress(100, (progress.coerceAtLeast(0f) * 100).toInt(), progress < 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp())
            .build()
    }

    private fun notifyProgress(title: String?, progress: Float) {
        runCatching { manager().notify(NOTIFICATION_ID, progressNotification(title, progress)) }
    }

    private fun notifyDone(title: String) = notifyEnd(title, tr("Downloaded"), android.R.drawable.stat_sys_download_done)
    private fun notifyFailed(title: String) = notifyEnd(title, tr("Download failed"), android.R.drawable.stat_notify_error)

    private fun notifyEnd(title: String, text: String, icon: Int) {
        ensureChannel()
        runCatching {
            manager().notify(
                title.hashCode(),
                NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(icon)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setAutoCancel(true)
                    .setContentIntent(openApp())
                    .build(),
            )
        }
    }
}

/** YouTube answered 403 Forbidden for a stream link. */
private class ForbiddenException : IllegalStateException("Download failed: HTTP 403")
