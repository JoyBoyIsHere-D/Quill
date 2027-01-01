package dev.quill.journal

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.quill.journal.data.preferences.ThemeMode
import dev.quill.journal.data.repository.Browse
import dev.quill.journal.data.repository.Insights
import dev.quill.journal.feature.explore.SearchScreen
import dev.quill.journal.feature.explore.StatsScreen
import dev.quill.journal.feature.calendar.CalendarScreen
import dev.quill.journal.feature.editor.EntryScreen
import dev.quill.journal.feature.journal.JournalViewModel
import dev.quill.journal.feature.settings.BackupScreen
import dev.quill.journal.feature.settings.BackupViewModel
import dev.quill.journal.feature.journal.JournalScreen
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow

private enum class Tab(val label: Int, val icon: Int) {
    JOURNAL(R.string.journal, R.drawable.ic_journal),
    CALENDAR(R.string.calendar, R.drawable.ic_calendar),
    SEARCH(R.string.search, R.drawable.ic_search),
    STATS(R.string.stats, R.drawable.ic_stats),
}

@Composable
fun QuillApp(
    mode: ThemeMode, onMode: (ThemeMode) -> Unit, errors: Flow<Unit>,
    journal: JournalViewModel, backup: BackupViewModel,
) {
    val state by journal.state.collectAsStateWithLifecycle()
    var journalMonth by rememberSaveable { mutableStateOf<String?>(null) }
    val list = key(journalMonth) { rememberLazyListState() }
    val calendarScroll = rememberScrollState()
    var tab by rememberSaveable { mutableStateOf(Tab.JOURNAL) }
    var showAppearance by rememberSaveable { mutableStateOf(false) }
    var showBackup by rememberSaveable { mutableStateOf(false) }
    // Null means follow today, including across midnight and time zone changes.
    var selectedDay by rememberSaveable { mutableStateOf<Long?>(null) }
    val today by produceState(LocalDate.now()) {
        while (true) {
            delay(60_000)
            value = LocalDate.now()
        }
    }
    val messages = remember { SnackbarHostState() }
    val errorMessage = stringResource(R.string.preference_error)
    LaunchedEffect(errors) { errors.collect { messages.showSnackbar(errorMessage) } }

    val selected = selectedDay?.let(LocalDate::ofEpochDay) ?: today
    val month = journalMonth?.let(YearMonth::parse) ?: YearMonth.from(today)
    var year by rememberSaveable { mutableStateOf<Int?>(null) }
    val results = remember(state.search) { androidx.compose.foundation.lazy.LazyListState() }
    val target = when (tab) {
        Tab.CALENDAR -> Browse(YearMonth.from(selected), selected)
        Tab.JOURNAL -> Browse(month)
        Tab.SEARCH -> Browse(month, explore = state.search)
        Tab.STATS -> Browse(month, explore = Insights(year))
    }
    LaunchedEffect(target) { journal.browse(target) }
    if (state.editor != null || state.reader != null) {
        Surface(Modifier.fillMaxSize()) { EntryScreen(state, journal) }
        return
    }
    val index = state.index
    if (index == null || state.unavailable) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(28.dp).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                if (state.unavailable) {
                    Text(stringResource(R.string.locked), style = MaterialTheme.typography.headlineMedium)
                    Text(stringResource(R.string.locked_detail), Modifier.padding(vertical = 18.dp))
                    Button(onClick = journal::connect) { Text(stringResource(R.string.retry)) }
                } else CircularProgressIndicator()
            }
        }
        return
    }
    if (showBackup) {
        BackupScreen(backup) { showBackup = false }
        return
    }
    val failure = stringResource(R.string.failed)
    LaunchedEffect(state.failed) { if (state.failed) messages.showSnackbar(failure) }
    val scope = rememberCoroutineScope()
    BackHandler(tab != Tab.JOURNAL) { tab = Tab.JOURNAL }
    Scaffold(
        snackbarHost = { SnackbarHost(messages) },
        topBar = {
            Row(
                Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Horizontal + WindowInsetsSides.Top
                )).padding(start = 22.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_nib), null, Modifier.size(30.dp),
                    tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.app_name), Modifier.padding(start = 8.dp).weight(1f),
                    style = MaterialTheme.typography.headlineMedium)
                IconButton(onClick = { showAppearance = true }) {
                    Icon(painterResource(R.drawable.ic_appearance), stringResource(R.string.settings))
                }
            }
        },
        bottomBar = {
            HorizontalDivider()
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                for (item in Tab.entries) {
                    NavigationBarItem(
                        selected = tab == item,
                        onClick = { tab = item },
                        icon = { Icon(painterResource(item.icon), null) },
                        label = { Text(stringResource(item.label)) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            when (tab) {
                Tab.SEARCH -> SearchScreen(today, state.search, index.takeIf { it.window == target },
                    results, journal::search, journal::read)
                Tab.STATS -> if (index.window == target && index.stats != null) {
                    StatsScreen(index.stats, year, { year = it }) {
                        journal.search(it)
                        tab = Tab.SEARCH
                    }
                } else CircularProgressIndicator()
                Tab.JOURNAL -> if (index.window == target) {
                    JournalScreen(today, index, list, journal) { next ->
                        if (next == month || next == null) scope.launch { list.scrollToItem(0) }
                        journalMonth = next?.toString()
                    }
                } else CircularProgressIndicator()
                Tab.CALENDAR -> CalendarScreen(
                    today = today,
                    selected = selected,
                    onSelect = { selectedDay = it?.toEpochDay() },
                    entries = if (index.window == target) index.entries else emptyList(),
                    counts = if (index.window.month == target.month) index.counts else emptyMap(),
                    loading = index.window != target,
                    scroll = calendarScroll,
                    onRead = journal::read,
                    onNew = { journal.newEntry(selected) },
                )
            }
        }
    }

    if (showAppearance) {
        val close = { showAppearance = false }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.settings)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TextButton(
                        enabled = !state.busy,
                        onClick = {
                            close()
                            showBackup = true
                        },
                    ) { Text(stringResource(R.string.backup_settings)) }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.authentication), Modifier.weight(1f))
                        val label = stringResource(R.string.authentication)
                        Switch(
                            checked = state.authentication,
                            onCheckedChange = journal::setAuthentication,
                            enabled = !state.busy,
                            modifier = Modifier.semantics { contentDescription = label },
                        )
                    }
                    Text(stringResource(if (state.authentication) R.string.auth_on else R.string.auth_off),
                        style = MaterialTheme.typography.bodySmall)
                    if (state.authenticationError) {
                        Text(stringResource(R.string.auth_failed), color = MaterialTheme.colorScheme.error)
                    }
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    Text(stringResource(R.string.appearance), style = MaterialTheme.typography.titleMedium)
                    Column(Modifier.selectableGroup()) {
                        for (option in ThemeMode.entries) {
                            val label = when (option) {
                                ThemeMode.SYSTEM -> R.string.theme_system
                                ThemeMode.LIGHT -> R.string.theme_light
                                ThemeMode.DARK -> R.string.theme_dark
                            }
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                    .selectable(mode == option, role = Role.RadioButton) { onMode(option) },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = mode == option, onClick = null)
                                Text(stringResource(label), Modifier.padding(start = 12.dp))
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.done)) } },
        )
    }
}
