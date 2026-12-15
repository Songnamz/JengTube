package xyz.jeng.jengtube.ui.video

import xyz.jeng.jengtube.i18n.tr

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.jeng.jengtube.player.Chapter
import xyz.jeng.jengtube.player.PlaybackController
import xyz.jeng.jengtube.player.PlaybackUiState
import xyz.jeng.jengtube.sponsor.SkipSegment
import xyz.jeng.jengtube.sponsor.SponsorBlock

/** Thickness of the seek bar's line. */
val SeekTrackHeight = 3.dp

/** SponsorBlock parts as colored bars and chapter starts as gaps, drawn over the seek bar's track. */
@Composable
fun SeekMarks(segments: List<SkipSegment>, chapters: List<Chapter>, durationMs: Long, modifier: Modifier = Modifier) {
    if (durationMs <= 0 || (segments.isEmpty() && chapters.size < 2)) return
    Canvas(modifier.fillMaxWidth().height(SeekTrackHeight)) {
        segments.forEach { s ->
            val color = SponsorBlock.category(s.category)?.color?.let { Color(it) } ?: return@forEach
            val start = (s.startMs.toFloat() / durationMs).coerceIn(0f, 1f) * size.width
            val end = (s.endMs.toFloat() / durationMs).coerceIn(0f, 1f) * size.width
            drawRect(color, Offset(start, 0f), Size((end - start).coerceAtLeast(2f), size.height))
        }
        chapters.drop(1).forEach { c ->
            val x = (c.startMs.toFloat() / durationMs).coerceIn(0f, 1f) * size.width
            drawRect(Color.Black, Offset(x - 1.5f, -2f), Size(3f, size.height + 4f))
        }
    }
}

/** The chapter playing at [positionMs]. */
fun chapterAt(chapters: List<Chapter>, positionMs: Long): Chapter? = chapters.lastOrNull { it.startMs <= positionMs }

/**
 * "Skipped sponsor · Undo" after an automatic skip, or "Skip intro" while a part plays that isn't
 * skipped automatically. Sits in the player's bottom-left corner.
 */
@Composable
fun SkipBadge(controller: PlaybackController, state: PlaybackUiState, modifier: Modifier = Modifier) {
    val notice = state.skipNotice
    val offer = state.activeSegment
    val shape = RoundedCornerShape(18.dp)
    when {
        notice != null -> Row(
            modifier.background(Color.Black.copy(alpha = 0.75f), shape).padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Dot(notice.category)
            Text(
                tr("Skipped %s", label(notice.category)),
                color = Color.White,
                fontSize = 13.sp,
                modifier = Modifier.padding(start = 8.dp),
            )
            Text(
                tr("UNDO"),
                color = Color(0xFF3EA6FF),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable { controller.undoSkip() }.padding(horizontal = 12.dp, vertical = 9.dp),
            )
            Icon(
                Icons.Outlined.Close,
                tr("Close"),
                tint = Color.White.copy(alpha = 0.7f),
                modifier = Modifier.clickable { controller.dismissSkipNotice() }.padding(end = 10.dp).size(18.dp),
            )
        }
        offer != null -> Row(
            modifier
                .background(Color.Black.copy(alpha = 0.75f), shape)
                .clickable { controller.skipSegment(offer) }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Dot(offer.category)
            Text(tr("Skip %s", label(offer.category)), color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 8.dp))
            Icon(Icons.Filled.SkipNext, null, tint = Color.White, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun Dot(category: String) {
    val color = SponsorBlock.category(category)?.color?.let { Color(it) } ?: Color.White
    Box(Modifier.size(8.dp).background(color, CircleShape))
}

private fun label(category: String) = when (category) {
    "sponsor" -> tr("sponsor")
    "selfpromo" -> tr("self promotion")
    "interaction" -> tr("reminder")
    "intro" -> tr("intro")
    "outro" -> tr("credits")
    "preview" -> tr("preview")
    "music_offtopic" -> tr("non-music part")
    "filler" -> tr("filler")
    else -> tr("segment")
}
