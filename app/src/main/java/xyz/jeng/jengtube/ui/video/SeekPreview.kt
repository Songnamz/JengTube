package xyz.jeng.jengtube.ui.video

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import xyz.jeng.jengtube.data.Format
import xyz.jeng.jengtube.player.Storyboard

private val PREVIEW_WIDTH = 160.dp

/**
 * The frame at [positionMs] and its time, shown above the seek bar while dragging. It follows the
 * finger: [fraction] is how far along the bar it is (0..1).
 */
@Composable
fun SeekPreview(storyboard: Storyboard, positionMs: Long, fraction: Float, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    // Sprite pages already loaded for this video (a page holds many frames).
    val pages = remember(storyboard) { mutableStateMapOf<String, ImageBitmap>() }
    val frame = storyboard.frameAt(positionMs)
    val url = frame?.first
    LaunchedEffect(url) {
        if (url == null || url in pages) return@LaunchedEffect
        val request = ImageRequest.Builder(context).data(url).allowHardware(false).build()
        val result = SingletonImageLoader.get(context).execute(request)
        (result as? SuccessResult)?.image?.toBitmap()?.asImageBitmap()?.let { pages[url] = it }
    }
    val previewHeight = PREVIEW_WIDTH * storyboard.frameHeight.toFloat() / storyboard.frameWidth.coerceAtLeast(1)

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val x = (maxWidth * fraction - PREVIEW_WIDTH / 2).coerceIn(0.dp, (maxWidth - PREVIEW_WIDTH).coerceAtLeast(0.dp))
        Column(Modifier.offset(x = x), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier
                    .size(PREVIEW_WIDTH, previewHeight)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black)
                    .border(1.dp, Color.White, RoundedCornerShape(6.dp))
            ) {
                val page = url?.let { pages[it] }
                if (page != null && frame != null) {
                    Canvas(Modifier.size(PREVIEW_WIDTH, previewHeight)) {
                        drawImage(
                            page,
                            srcOffset = IntOffset(frame.second, frame.third),
                            srcSize = IntSize(storyboard.frameWidth, storyboard.frameHeight),
                            dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                        )
                    }
                }
            }
            Text(
                Format.millis(positionMs),
                color = Color.White,
                fontSize = 13.sp,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}
