package io.github.mohnstollen.news.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mohnstollen.news.data.HistoryItem
import io.github.mohnstollen.news.playback.Episodes
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val HISTORY_LIMIT = 500
private val DAY_FORMAT = DateTimeFormatter.ofPattern("EEEE, d. MMMM yyyy", Locale.GERMAN)

/** What was listened to, by day, the latest first; from all devices that sync. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(onBack: () -> Unit, onOpenArticle: (Long) -> Unit) {
    val repo = LocalContext.current.container.repository
    // null while loading.
    val history by remember { repo.listenDao.observeHistory(HISTORY_LIMIT) }.collectAsStateWithLifecycle(null)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Verlauf") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück") }
                },
            )
        },
        bottomBar = { MiniPlayer(onOpenArticle = onOpenArticle) },
    ) { padding ->
        val items = history ?: return@Scaffold
        if (items.isEmpty()) {
            Box(Modifier.padding(padding).fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    "Noch nichts gehört. Sobald du Folgen abspielst, stehen sie hier nach Tagen.",
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Scaffold
        }
        val today = LocalDate.now().toEpochDay()
        val days = remember(items) { items.groupBy { it.day } }
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            days.forEach { (day, episodes) ->
                item(key = "day$day") {
                    Text(
                        dayLabel(day, today),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                    )
                }
                // An episode heard on several days is listed on each.
                items(episodes, key = { "$day/${it.id}" }) { HistoryRow(it, onOpenArticle) }
            }
        }
    }
}

private fun dayLabel(day: Long, today: Long): String = when (day) {
    today -> "Heute"
    today - 1 -> "Gestern"
    else -> LocalDate.ofEpochDay(day).format(DAY_FORMAT)
}

@Composable
private fun HistoryRow(item: HistoryItem, onOpenArticle: (Long) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable { onOpenArticle(item.id) }
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Cover(item.imageUrl ?: item.feedImageUrl, item.feedTitle, 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    "${Episodes.total(item.listenedMs)} gehört".takeIf { item.listenedMs > 0 },
                    // As it stands now, not on that day.
                    if (item.playedAt > 0) "fertig" else Episodes.label(item.durationSeconds, item.playPosition, 0),
                    item.feedTitle,
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        EpisodePlayButton(item.id)
        QueueButton(item.id)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
}
