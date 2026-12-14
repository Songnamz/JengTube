@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.Format
import xyz.jeng.jengtube.i18n.I18n
import xyz.jeng.jengtube.i18n.tr
import xyz.jeng.jengtube.ui.theme.JengRed
import java.time.format.TextStyle
import java.util.Locale

private val LIMITS = listOf(0, 30, 60, 90, 120, 180)

/**
 * How much you watch: today, the last 7 days as bars (tap one for its total), your top channels,
 * and an optional daily limit that reminds you once you reach it.
 */
@Composable
fun WatchTimeScreen(onBack: () -> Unit) {
    val watchTime = LocalContext.current.appContainer.watchTime
    val todaySeconds by watchTime.today.collectAsStateWithLifecycle()
    val limit by watchTime.limitMinutes.collectAsStateWithLifecycle()
    // Re-read whenever today's total moves, so the bars stay current while something plays.
    val week = remember(todaySeconds / 60) { watchTime.lastDays(7) }
    val top = remember(todaySeconds / 60) { watchTime.topChannels(7).take(10) }
    var selected by remember { mutableIntStateOf(6) }
    val locale = if (I18n.thai) Locale.forLanguageTag("th") else Locale.ENGLISH

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr("Watch time")) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back")) } },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Column(Modifier.padding(16.dp)) {
                    Text(tr("Today"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(Format.watchTime(todaySeconds), style = MaterialTheme.typography.displaySmall)
                    val weekTotal = week.sumOf { it.second.seconds }
                    Text(
                        tr("Last 7 days: %s · about %s a day", Format.watchTime(weekTotal), Format.watchTime(weekTotal / 7)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                Column {
                    val (date, day) = week[selected.coerceIn(0, week.size - 1)]
                    val dayName = date.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
                    Text(
                        "$dayName ${date.dayOfMonth} · ${Format.watchTime(day.seconds)}",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    WeekBars(week.map { it.second.seconds }, week.map { it.first.dayOfWeek.getDisplayName(TextStyle.SHORT, locale) }, selected) { selected = it }
                }
            }

            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item {
                Text(tr("Top channels, last 7 days"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp))
            }
            if (top.isEmpty()) {
                item {
                    Text(
                        tr("Nothing yet. Time counts only while a video is playing."),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            } else {
                val max = top.first().second.coerceAtLeast(1)
                items(top, key = { it.first }) { (name, seconds) -> ChannelBar(name, seconds, seconds.toFloat() / max) }
            }

            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item {
                Column {
                Column(Modifier.padding(16.dp)) {
                    Text(tr("Daily limit"), style = MaterialTheme.typography.titleMedium)
                    Text(
                        tr("Get one reminder the day you reach it. Nothing is blocked."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(LIMITS) { minutes ->
                        FilterChip(
                            selected = minutes == limit,
                            onClick = { watchTime.setLimitMinutes(minutes) },
                            label = { Text(if (minutes == 0) tr("Off") else Format.watchTime(minutes * 60L)) },
                        )
                    }
                }
                }
            }
        }
    }
}

/** One thin bar per day, rounded at the top and sitting on the baseline; the selected day is red. */
@Composable
private fun WeekBars(values: List<Long>, labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val max = (values.maxOrNull() ?: 0L).coerceAtLeast(60)
    val muted = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
    Row(
        Modifier.fillMaxWidth().height(160.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        values.forEachIndexed { i, v ->
            Column(
                Modifier.weight(1f).fillMaxHeight().clickable { onSelect(i) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    val fraction = (v.toFloat() / max).coerceIn(0f, 1f)
                    if (fraction > 0f) {
                        Box(
                            Modifier
                                .width(20.dp)
                                .fillMaxHeight(fraction.coerceAtLeast(0.02f))
                                .background(if (i == selected) JengRed else muted, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    labels[i],
                    style = MaterialTheme.typography.labelSmall,
                    color = if (i == selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ChannelBar(name: String, seconds: Long, fraction: Float) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(Format.watchTime(seconds), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(
            Modifier
                .padding(top = 4.dp)
                .fillMaxWidth(fraction.coerceIn(0.02f, 1f))
                .height(6.dp)
                .background(JengRed.copy(alpha = 0.8f), RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)),
        )
    }
}
