package dev.quill.journal.feature.journal

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.quill.journal.R
import dev.quill.journal.data.local.Summary
import dev.quill.journal.data.repository.JournalIndex
import dev.quill.journal.feature.calendar.firstMonth
import dev.quill.journal.feature.calendar.lastMonth
import dev.quill.journal.feature.calendar.monthSwipe
import dev.quill.journal.feature.editor.DiscardDialog
import dev.quill.journal.feature.editor.MoodSequence
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun JournalScreen(
    today: LocalDate, index: JournalIndex, list: LazyListState, journal: JournalViewModel,
    navigate: (YearMonth?) -> Unit,
) {
    val newEntry = { journal.newEntry(today) }
    val nearby = listOfNotNull(index.nearby.earlier, index.nearby.later)
    if (index.entries.isEmpty() && index.drafts.isEmpty() && nearby.isEmpty()) {
        BlankJournal(today, newEntry)
        return
    }
    var discard by remember { mutableStateOf<String?>(null) }
    val dates = remember(index.entries) { index.entries.groupBy { it.day } }
    val dateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)
        .withLocale(LocalConfiguration.current.locales[0])
    Column(Modifier.widthIn(max = 680.dp).fillMaxSize().monthSwipe(index.window.month, navigate)) {
        JournalMonths(index.window.month, navigate)
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                state = list,
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 108.dp),
            ) {
                if (index.drafts.isNotEmpty()) {
                    item { Text(stringResource(R.string.drafts), style = MaterialTheme.typography.titleLarge) }
                    items(index.drafts, key = { "draft-${it.id}" }) { draft ->
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                                Text("${draft.day}   ·   ${draft.minute}", style = MaterialTheme.typography.labelLarge)
                                val preview = draft.title.ifBlank { draft.excerpt.trimStart() }
                                if (preview.isNotBlank()) {
                                    Text(preview, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                FlowRow {
                                    TextButton(onClick = { journal.resume(draft.id) }) { Text(stringResource(R.string.resume)) }
                                    TextButton(onClick = { discard = draft.id }) { Text(stringResource(R.string.discard)) }
                                }
                            }
                        }
                    }
                }
                if (index.entries.isEmpty()) {
                    item {
                        Column(Modifier.fillMaxWidth().padding(vertical = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(R.string.empty_month), style = MaterialTheme.typography.titleLarge)
                            for (day in nearby) {
                                val destination = YearMonth.from(LocalDate.parse(day))
                                TextButton(onClick = { navigate(destination) }) {
                                    Text(stringResource(R.string.jump_month, monthLabel(destination)))
                                }
                            }
                        }
                    }
                }
                for ((day, entries) in dates) {
                    item(key = day) {
                        Text(dateFormat.format(LocalDate.parse(day)), Modifier.padding(top = 22.dp, bottom = 6.dp),
                            style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    items(entries, key = { it.id }) { EntryRow(it, journal::read) }
                }
                if (dates.isNotEmpty() && index.nearby.earlier != null) {
                    item {
                        val previous = YearMonth.from(LocalDate.parse(index.nearby.earlier))
                        TextButton(onClick = { navigate(previous) }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.jump_month, monthLabel(previous)))
                        }
                    }
                }
            }
            ExtendedFloatingActionButton(
                onClick = newEntry,
                modifier = Modifier.align(Alignment.BottomEnd).padding(18.dp),
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(painterResource(R.drawable.ic_nib), null)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.new_entry))
            }
        }
    }
    discard?.let { id ->
        DiscardDialog({ discard = null }) {
            discard = null
            journal.discard(id)
        }
    }
}

@Composable
private fun monthLabel(month: YearMonth): String =
    month.format(DateTimeFormatter.ofPattern("LLLL yyyy", LocalConfiguration.current.locales[0]))

@Composable
private fun JournalMonths(month: YearMonth, navigate: (YearMonth?) -> Unit) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0]
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { navigate(month.minusMonths(1)) }, enabled = month > firstMonth) {
            Icon(painterResource(R.drawable.ic_previous), stringResource(R.string.previous_month))
        }
        TextButton(onClick = { choosing = true }, modifier = Modifier.weight(1f)) {
            Text(monthLabel(month), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        }
        IconButton(onClick = { navigate(month.plusMonths(1)) }, enabled = month < lastMonth) {
            Icon(painterResource(R.drawable.ic_next), stringResource(R.string.next_month))
        }
        TextButton(onClick = { navigate(null) }) { Text(stringResource(R.string.today)) }
    }
    HorizontalDivider()
    if (choosing) {
        var year by rememberSaveable { mutableIntStateOf(month.year) }
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.choose_month)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { year-- }, enabled = year > 1900) {
                            Icon(painterResource(R.drawable.ic_previous), stringResource(R.string.previous_year))
                        }
                        Text(year.toString(), style = MaterialTheme.typography.titleLarge)
                        IconButton(onClick = { year++ }, enabled = year < 2100) {
                            Icon(painterResource(R.drawable.ic_next), stringResource(R.string.next_year))
                        }
                    }
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        for (number in 1..12) {
                            val value = YearMonth.of(year, number)
                            TextButton(
                                onClick = { choosing = false; navigate(value) },
                                modifier = Modifier.widthIn(min = 76.dp),
                                colors = ButtonDefaults.textButtonColors(
                                    containerColor = if (value == month) MaterialTheme.colorScheme.primaryContainer
                                        else androidx.compose.ui.graphics.Color.Transparent,
                                ),
                            ) { Text(value.month.getDisplayName(TextStyle.SHORT_STANDALONE, locale)) }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { choosing = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}

@Composable
fun EntryRow(entry: Summary, onRead: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().clickable { onRead(entry.id) }.padding(vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(entry.minute, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (entry.favorite) {
                Icon(painterResource(R.drawable.ic_star_filled), stringResource(R.string.favorite),
                    modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
        if (entry.title.isNotBlank()) {
            Text(entry.title, style = MaterialTheme.typography.titleLarge,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (entry.excerpt.isNotBlank()) {
            Text(entry.excerpt, style = MaterialTheme.typography.bodyMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        MoodSequence(entry.moods)
    }
    HorizontalDivider()
}

@Composable
private fun BlankJournal(today: LocalDate, newEntry: () -> Unit) {
    val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)
        .withLocale(LocalConfiguration.current.locales[0])
    Column(
        Modifier.widthIn(max = 600.dp).fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        HorizontalDivider()
        Text(date.format(today), Modifier.padding(top = 20.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.weight(1f))
        Image(painterResource(R.drawable.notebook), null,
            Modifier.padding(top = 24.dp).width(232.dp).height(160.dp))
        Text(stringResource(R.string.empty_title), Modifier.padding(top = 18.dp),
            style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center)
        Text(stringResource(R.string.empty_body), Modifier.padding(top = 10.dp),
            style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = newEntry, modifier = Modifier.padding(top = 26.dp).heightIn(min = 48.dp)) {
            Icon(painterResource(R.drawable.ic_nib), null, Modifier.size(19.dp))
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.new_entry))
        }
        Spacer(Modifier.height(48.dp))
        Spacer(Modifier.weight(1f))
    }
}
