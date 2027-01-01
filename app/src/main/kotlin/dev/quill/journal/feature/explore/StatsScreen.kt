package dev.quill.journal.feature.explore

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.quill.journal.R
import dev.quill.journal.data.repository.Search
import dev.quill.journal.data.repository.Statistics
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle

@Composable
fun StatsScreen(stats: Statistics, year: Int?, select: (Int?) -> Unit, search: (Search) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val range = Search(from = year?.let { LocalDate.of(it, 1, 1) },
        through = year?.let { LocalDate.of(it, 12, 31) })
    LazyColumn(
        modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    ) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (option in listOf(null) + stats.years) {
                    FilterChip(selected = year == option, onClick = { select(option) },
                        label = { Text(option?.toString() ?: stringResource(R.string.all_time)) })
                }
            }
        }
        if (stats.total == 0) {
            item { Text(stringResource(R.string.stats_empty), Modifier.padding(top = 24.dp)) }
            return@LazyColumn
        }
        item {
            Card(Modifier.fillMaxWidth().padding(vertical = 12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(pluralStringResource(R.plurals.entry_count, stats.total, stats.total),
                        style = MaterialTheme.typography.headlineMedium)
                    Row {
                        Text(stringResource(R.string.writing_days), Modifier.weight(1f))
                        Text(stats.days.toString())
                    }
                    Row {
                        Text(stringResource(R.string.streak), Modifier.weight(1f))
                        Text(pluralStringResource(R.plurals.day_count, stats.longestStreak, stats.longestStreak))
                    }
                }
            }
            Text(stringResource(if (year == null) R.string.by_year else R.string.by_month),
                style = MaterialTheme.typography.titleLarge)
        }
        val peak = stats.frequency.values.max()
        for ((period, count) in stats.frequency) {
            item {
                val month = year?.let { YearMonth.of(it, period) }
                val label = month?.month?.getDisplayName(TextStyle.SHORT_STANDALONE, locale) ?: period.toString()
                CountBar(label, count, peak) {
                    if (month == null) select(period)
                    else search(Search(from = month.atDay(1), through = month.atEndOfMonth()))
                }
            }
        }
        item {
            HorizontalDivider(Modifier.padding(vertical = 16.dp))
            Text(stringResource(R.string.moods), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.mood_explanation), style = MaterialTheme.typography.bodySmall)
        }
        for ((symbol, count) in stats.moods) {
            item {
                CountBar(symbol.ifEmpty { stringResource(R.string.no_mood) }, count, stats.total) {
                    search(range.copy(mood = symbol))
                }
            }
        }
    }
}

@Composable
private fun CountBar(label: String, count: Int, maximum: Int, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = count > 0, onClick = onClick).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(84.dp))
        LinearProgressIndicator(progress = { count.toFloat() / maximum },
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
        Text(count.toString(), style = MaterialTheme.typography.labelLarge)
    }
}
