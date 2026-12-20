@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.video

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.media3.common.text.CueGroup
import kotlinx.coroutines.delay
import xyz.jeng.jengtube.data.Format
import xyz.jeng.jengtube.data.TranscriptLine
import xyz.jeng.jengtube.data.Transcripts
import xyz.jeng.jengtube.i18n.tr
import xyz.jeng.jengtube.player.CaptionOption
import xyz.jeng.jengtube.player.PlaybackController
import xyz.jeng.jengtube.player.PlaybackUiState
import xyz.jeng.jengtube.ui.theme.JengRed

/**
 * Both caption languages together at the bottom of the picture: the normal captions, and the second
 * language right under them (in a softer yellow, so the two are easy to tell apart).
 */
@Composable
fun StackedCaptions(controller: PlaybackController, state: PlaybackUiState, modifier: Modifier = Modifier) {
    if (state.secondCaption == null) return
    val player = controller.player
    // The normal captions, as the player hands them out.
    var primary by remember(player) { mutableStateOf<String?>(null) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onCues(cueGroup: CueGroup) {
                primary = cueGroup.cues.mapNotNull { it.text?.toString()?.trim() }.filter { it.isNotEmpty() }
                    .joinToString("\n").ifEmpty { null }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    val lines = state.secondLines
    var second by remember(lines) { mutableStateOf<String?>(null) }
    LaunchedEffect(lines) {
        while (true) {
            second = if (lines.isEmpty()) null else Transcripts.lineAt(lines, controller.activePlayer.currentPosition)?.text
            delay(150)
        }
    }
    val note = if (lines.isEmpty()) state.secondCaptionNote else null
    if (primary == null && second == null && note == null) return
    Column(modifier.padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        primary?.let { CaptionText(it, Color.White, 16) }
        second?.let { CaptionText(it, Color(0xFFFFE082), 15) }
        note?.let { CaptionText(it, Color.White, 13) }
    }
}

@Composable
private fun CaptionText(text: String, color: Color, size: Int) {
    Text(
        text,
        color = color,
        fontSize = size.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .padding(top = 2.dp)
            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/**
 * Everything said in the video, from its captions: type a word to find every moment it comes up,
 * tap a line to jump there.
 */
@Composable
fun TranscriptSheet(controller: PlaybackController, state: PlaybackUiState, onDismiss: () -> Unit) {
    val captions = state.captions
    var track by remember {
        mutableStateOf<CaptionOption?>(state.selectedCaption ?: captions.firstOrNull { !it.autoGenerated } ?: captions.firstOrNull())
    }
    var lines by remember { mutableStateOf<List<TranscriptLine>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    // Web player: the caption list may not be there yet.
    var findingTracks by remember { mutableStateOf(captions.isEmpty()) }
    LaunchedEffect(Unit) {
        if (!findingTracks) return@LaunchedEffect
        val found = controller.captionsForSearch()
        if (track == null) track = found.firstOrNull { !it.autoGenerated } ?: found.firstOrNull()
        findingTracks = false
    }

    LaunchedEffect(track) {
        val t = track ?: return@LaunchedEffect
        lines = null
        error = null
        try {
            lines = Transcripts.load(Transcripts.srv1Url(t.stream.content))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.85f).navigationBarsPadding()) {
            Text(
                tr("Search in video"),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(tr("Find words said in this video")) },
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            if (captions.size > 1) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(captions, key = { it.label }) { c ->
                        FilterChip(selected = c == track, onClick = { track = c }, label = { Text(c.label) })
                    }
                }
            }
            val all = lines
            when {
                track == null && findingTracks ->
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                track == null -> Message(tr("This video has no captions to search."))
                error != null -> Message(tr("Couldn't load the captions: %s", error.orEmpty()))
                all == null -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else -> {
                    val q = query.trim()
                    val shown = if (q.isEmpty()) all else all.filter { it.text.contains(q, ignoreCase = true) }
                    if (q.isNotEmpty()) {
                        Text(
                            tr("%d moment(s)", shown.size),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                        items(shown, key = { "${it.startMs}-${it.text.hashCode()}" }) { line ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        controller.seekTo(line.startMs)
                                        onDismiss()
                                    }
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    Format.millis(line.startMs),
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.width(64.dp),
                                )
                                Text(highlight(line.text, q), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Message(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(16.dp),
    )
}

/** [text] with every match of [query] in bold red. */
private fun highlight(text: String, query: String) = buildAnnotatedString {
    if (query.isEmpty()) {
        append(text)
        return@buildAnnotatedString
    }
    var from = 0
    while (true) {
        val at = text.indexOf(query, from, ignoreCase = true)
        if (at < 0) break
        append(text.substring(from, at))
        withStyle(SpanStyle(color = JengRed, fontWeight = FontWeight.Bold)) { append(text.substring(at, at + query.length)) }
        from = at + query.length
    }
    append(text.substring(from))
}
