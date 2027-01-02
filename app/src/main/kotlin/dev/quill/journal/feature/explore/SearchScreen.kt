package dev.quill.journal.feature.explore

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.quill.journal.R
import dev.quill.journal.data.repository.JournalIndex
import dev.quill.journal.data.repository.Search
import dev.quill.journal.feature.calendar.DateChooser
import dev.quill.journal.feature.journal.EntryRow
import java.time.LocalDate

@Composable
fun SearchScreen(
    today: LocalDate,
    filters: Search,
    index: JournalIndex?,
    list: LazyListState,
    onChange: (Search) -> Unit,
    onRead: (String) -> Unit,
) {
    var dialog by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Column(Modifier.widthIn(max = 640.dp).fillMaxSize().imePadding().padding(horizontal = 20.dp)) {
        CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
            OutlinedTextField(
                value = filters.text,
                onValueChange = { onChange(filters.copy(text = it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.search_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            FilterChip(
                selected = filters.favoritesOnly,
                onClick = {
                    focus.clearFocus()
                    onChange(filters.copy(favoritesOnly = !filters.favoritesOnly))
                },
                leadingIcon = {
                    Icon(painterResource(if (filters.favoritesOnly) R.drawable.ic_star_filled else R.drawable.ic_star),
                        null, Modifier.size(18.dp))
                },
                label = { Text(stringResource(R.string.favorites)) },
            )
            TextButton(onClick = { focus.clearFocus(); dialog = true }, enabled = index != null) {
                Text(stringResource(R.string.filters))
            }
            if (filters != Search()) {
                TextButton(onClick = { onChange(Search()) }) { Text(stringResource(R.string.reset_search)) }
            }
            Spacer(Modifier.weight(1f))
            index?.entries?.size?.let { Text(pluralStringResource(R.plurals.entry_count, it, it)) }
        }
        val summary = listOfNotNull(
            filters.from?.let { stringResource(R.string.from_day, it) },
            filters.through?.let { stringResource(R.string.through_day, it) },
            filters.mood?.ifEmpty { stringResource(R.string.no_mood) },
        )
        if (summary.isNotEmpty()) Text(summary.joinToString("  "), style = MaterialTheme.typography.labelLarge)
        if (index == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            if (dialog) FilterDialog(today, filters, index.symbols, { dialog = false }) {
                dialog = false
                onChange(it)
            }
            LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
                if (index.entries.isEmpty()) item {
                    Column(Modifier.padding(vertical = 24.dp)) {
                        if (filters.favoritesOnly && !index.hasFavorites) {
                            Text(stringResource(R.string.no_favorites), style = MaterialTheme.typography.titleLarge)
                            Text(stringResource(R.string.favorite_hint))
                        } else {
                            Text(stringResource(R.string.no_results))
                        }
                        if (filters.favoritesOnly) {
                            TextButton(onClick = { onChange(filters.copy(favoritesOnly = false)) }) {
                                Text(stringResource(R.string.clear_favorites_filter))
                            }
                        }
                    }
                }
                items(index.entries, key = { it.id }) { entry ->
                    Text(entry.day, Modifier.padding(top = 14.dp), color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.titleMedium)
                    EntryRow(entry, onRead)
                }
            }
        }
    }
}

@Composable
private fun FilterDialog(
    today: LocalDate,
    original: Search,
    symbols: List<String>,
    dismiss: () -> Unit,
    apply: (Search) -> Unit,
) {
    var pending by remember { mutableStateOf(original) }
    var pickingStart by remember { mutableStateOf<Boolean?>(null) }
    val from = pending.from
    val through = pending.through
    val valid = from == null || through == null || through >= from
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.filters)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val any = stringResource(R.string.any_day)
                TextButton(onClick = { pickingStart = true }) {
                    Text(stringResource(R.string.from_day, from ?: any))
                }
                TextButton(onClick = { pickingStart = false }) {
                    Text(stringResource(R.string.through_day, through ?: any))
                }
                if (!valid) Text(stringResource(R.string.invalid_range), color = MaterialTheme.colorScheme.error)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (symbol in listOf(null, "") + symbols) {
                        FilterChip(selected = pending.mood == symbol,
                            onClick = { pending = pending.copy(mood = symbol) },
                            label = {
                                Text(when (symbol) {
                                    null -> stringResource(R.string.all_moods)
                                    "" -> stringResource(R.string.no_mood)
                                    else -> symbol
                                })
                            })
                    }
                }
                TextButton(onClick = { pending = Search(text = original.text) }) {
                    Text(stringResource(R.string.reset_search))
                }
            }
        },
        confirmButton = {
            Button(onClick = { apply(pending) }, enabled = valid) { Text(stringResource(R.string.done)) }
        },
        dismissButton = {
            TextButton(onClick = dismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
    pickingStart?.let { start ->
        DateChooser((if (start) from ?: through else through ?: from) ?: today, { pickingStart = null }) {
            pending = if (start) pending.copy(from = it) else pending.copy(through = it)
            pickingStart = null
        }
    }
}
