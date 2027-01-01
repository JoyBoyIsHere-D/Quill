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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.quill.journal.data.preferences.ThemeMode
import dev.quill.journal.feature.calendar.CalendarScreen
import dev.quill.journal.feature.editor.EntryScreen
import dev.quill.journal.feature.journal.JournalViewModel
import dev.quill.journal.feature.journal.JournalScreen
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

private enum class Tab(val label: Int, val icon: Int) {
    JOURNAL(R.string.journal, R.drawable.ic_journal),
    CALENDAR(R.string.calendar, R.drawable.ic_calendar),
}

@Composable
fun QuillApp(mode: ThemeMode, onMode: (ThemeMode) -> Unit, errors: Flow<Unit>, journal: JournalViewModel) {
    val state by journal.state.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    val calendarScroll = rememberScrollState()
    var tab by rememberSaveable { mutableStateOf(Tab.JOURNAL) }
    var showAppearance by rememberSaveable { mutableStateOf(false) }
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
    val failure = stringResource(R.string.failed)
    LaunchedEffect(state.failed) { if (state.failed) messages.showSnackbar(failure) }
    val selected = selectedDay?.let(LocalDate::ofEpochDay) ?: today
    BackHandler(tab == Tab.CALENDAR) { tab = Tab.JOURNAL }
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
                    Icon(painterResource(R.drawable.ic_appearance), stringResource(R.string.appearance))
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
                Tab.JOURNAL -> JournalScreen(today, index, list, journal)
                Tab.CALENDAR -> CalendarScreen(
                    today = today,
                    selected = selected,
                    onSelect = { selectedDay = it?.toEpochDay() },
                    entries = index.entries,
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
            title = { Text(stringResource(R.string.appearance)) },
            text = {
                Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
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
            },
            confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.done)) } },
        )
    }
}
