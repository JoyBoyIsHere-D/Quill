package dev.quill.journal.feature.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.quill.journal.R
import dev.quill.journal.data.local.Summary
import dev.quill.journal.feature.journal.EntryRow
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.WeekFields

@Composable
fun CalendarScreen(
    today: LocalDate,
    selected: LocalDate,
    onSelect: (LocalDate?) -> Unit,
    entries: List<Summary>,
    counts: Map<String, Int>,
    loading: Boolean,
    scroll: ScrollState,
    onRead: (String) -> Unit,
    onNew: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val month = YearMonth.from(selected)
    val fullDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)
    val firstDay = WeekFields.of(locale).firstDayOfWeek
    val weeks = remember(month, firstDay) { monthGrid(month, firstDay) }
    var showPicker by rememberSaveable { mutableStateOf(false) }

    Column(
        Modifier.widthIn(max = 560.dp).fillMaxSize()
            .monthSwipe(month) { onSelect(it.atDay(minOf(selected.dayOfMonth, it.lengthOfMonth()))) }
            .verticalScroll(scroll)
            .padding(horizontal = 12.dp),
    ) {
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onSelect(selected.minusMonths(1)) },
                enabled = month > firstMonth) {
                Icon(painterResource(R.drawable.ic_previous), stringResource(R.string.previous_month))
            }
            TextButton(onClick = { showPicker = true }, modifier = Modifier.weight(1f)) {
                Text(month.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale)),
                    textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
            }
            IconButton(onClick = { onSelect(selected.plusMonths(1)) },
                enabled = month < lastMonth) {
                Icon(painterResource(R.drawable.ic_next), stringResource(R.string.next_month))
            }
        }
        BoxWithConstraints {
            val list = maxWidth < 336.dp || LocalConfiguration.current.fontScale > 1.4f
            Column {
                if (!list) {
                    Row(Modifier.padding(bottom = 6.dp)) {
                        repeat(7) { index ->
                            Text(firstDay.plus(index.toLong()).getDisplayName(TextStyle.NARROW_STANDALONE, locale),
                                Modifier.weight(1f), textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                val rows = if (list) weeks.flatten().filterNotNull().chunked(1) else weeks
                for (row in rows) {
                    Row(Modifier.fillMaxWidth()) {
                        for (date in row) {
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                if (date != null) {
                                    val label = if (date == today) {
                                        stringResource(R.string.today_label, fullDate.format(date))
                                    } else fullDate.format(date)
                                    DayButton(date, label, date == selected, date == today, list,
                                        counts[date.toString()] ?: 0) {
                                        onSelect(date)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = 18.dp))
        Row(Modifier.padding(start = 12.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(fullDate.format(selected), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = { onSelect(null) }) { Text(stringResource(R.string.today)) }
        }
        if (loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else if (entries.isEmpty()) {
            Text(stringResource(R.string.empty_day), Modifier.padding(start = 12.dp, top = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Button(onClick = onNew, modifier = Modifier.padding(12.dp).heightIn(min = 48.dp)) {
            Text(stringResource(R.string.new_entry))
        }
        entries.forEach { EntryRow(it, onRead) }
    }

    if (showPicker) {
        DateChooser(selected, { showPicker = false }) {
            onSelect(it)
            showPicker = false
        }
    }
}

@Composable
private fun DayButton(
    date: LocalDate,
    label: String,
    selected: Boolean,
    today: Boolean,
    list: Boolean,
    count: Int,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = if (list) MaterialTheme.shapes.medium else CircleShape
    val size = if (list) Modifier.fillMaxWidth().heightIn(min = 48.dp) else Modifier.width(48.dp).heightIn(min = 54.dp)
    val countText = pluralStringResource(R.plurals.entry_count, count, count)
    val ink = if (selected) colors.onPrimary else colors.onSurface
    val style = when {
        selected -> Modifier.background(colors.primary, shape)
        today -> Modifier.border(1.dp, colors.primary, shape)
        else -> Modifier
    }
    Box(
        size.clip(shape).selectable(selected, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "$label, $countText" }.padding(2.dp).then(style),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (list) label else date.dayOfMonth.toString(), color = ink,
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            Box(Modifier.heightIn(min = 16.dp), contentAlignment = Alignment.Center) {
                when {
                    list -> Text(countText, color = ink, style = MaterialTheme.typography.labelSmall)
                    count == 1 -> Box(Modifier.size(5.dp).background(
                        if (selected) ink else colors.primary, CircleShape))
                    count > 1 -> Text(if (count > 99) "99+" else count.toString(),
                        Modifier.background(if (selected) colors.onPrimary else colors.primaryContainer,
                            CircleShape).padding(horizontal = 5.dp),
                        color = if (selected) colors.primary else colors.onPrimaryContainer,
                        style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateChooser(selected: LocalDate, onDismiss: () -> Unit, onPick: (LocalDate) -> Unit) {
    // Material's date picker encodes a civil day as UTC midnight.
    val dayMillis = 86_400_000L
    val state = rememberDatePickerState(initialSelectedDateMillis = selected.toEpochDay() * dayMillis)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = state.selectedDateMillis != null,
                onClick = { state.selectedDateMillis?.let { onPick(LocalDate.ofEpochDay(it / dayMillis)) } },
            ) { Text(stringResource(R.string.choose_date)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    ) { DatePicker(state) }
}
