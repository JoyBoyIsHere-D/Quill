package dev.quill.journal.feature.editor

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.quill.journal.R
import dev.quill.journal.data.local.Draft
import dev.quill.journal.feature.calendar.DateChooser
import dev.quill.journal.feature.journal.DraftStatus
import dev.quill.journal.feature.journal.FavoriteNotice
import dev.quill.journal.feature.journal.JournalState
import dev.quill.journal.feature.journal.JournalViewModel
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun EntryScreen(state: JournalState, journal: JournalViewModel) {
    val editor = state.editor
    val reader = state.reader
    val draft = editor?.draft ?: reader?.content ?: return
    val editing = editor != null
    val hasDraft = state.index?.drafts?.any { it.entryId == draft.entryId } == true
    val close = if (editing) journal::closeEditor else journal::closeReader
    var confirm by remember { mutableStateOf(false) }
    BackHandler { if (!state.busy) close() }

    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = close, enabled = !state.busy) { Text(stringResource(R.string.close)) }
            val label = when (editor?.status) {
                DraftStatus.PENDING -> R.string.saving
                DraftStatus.STORED -> R.string.stored
                else -> if (draft.entryId == null) R.string.new_entry else R.string.entry
            }
            Text(stringResource(label), Modifier.weight(1f).widthIn(min = 52.dp).padding(horizontal = 8.dp),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (editing) {
                Button(onClick = journal::save, enabled = !state.busy && draft.hasContent) {
                    Text(stringResource(if (editor.status == DraftStatus.CONFLICT) R.string.save_copy else R.string.save))
                }
            } else if (reader != null) {
                IconToggleButton(
                    checked = reader.favorite,
                    onCheckedChange = { journal.setFavorite(reader, it) },
                    enabled = !state.busy,
                    modifier = Modifier.size(48.dp),
                    colors = IconButtonDefaults.iconToggleButtonColors(
                        checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                ) {
                    Icon(
                        painterResource(if (reader.favorite) R.drawable.ic_star_filled else R.drawable.ic_star),
                        stringResource(R.string.favorite),
                    )
                }
                Button(onClick = journal::edit, enabled = !state.busy) {
                    Text(stringResource(if (hasDraft) R.string.resume_edit else R.string.edit))
                }
            }
        }
        HorizontalDivider()
        if (!editing && reader != null) {
            val messages = remember { SnackbarHostState() }
            val notice = state.favoriteNotice
            val failed = notice == FavoriteNotice.FAILED
            val message = stringResource(when {
                failed -> R.string.favorite_failed
                reader.favorite -> R.string.favorite_added
                else -> R.string.favorite_removed
            })
            val action = stringResource(if (failed) R.string.retry else R.string.undo)
            LaunchedEffect(reader, notice) {
                if (notice == null) return@LaunchedEffect
                val result = messages.showSnackbar(message, action, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) {
                    // A failure leaves the previous value in place. Undo reverses a committed change.
                    journal.setFavorite(reader, !reader.favorite)
                }
            }
            SnackbarHost(messages)
        }
        val warning = when {
            editor?.status == DraftStatus.CONFLICT -> R.string.conflict
            editor?.status == DraftStatus.FAILED -> R.string.save_failed
            state.failed -> R.string.failed
            else -> null
        }
        if (warning != null) {
            Text(stringResource(warning), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
        }
        // Only encrypted drafts persist text. Don't let field state enter an activity Bundle.
        CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
            Column(
                Modifier.align(Alignment.CenterHorizontally).widthIn(max = 680.dp).fillMaxSize()
                    .verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 12.dp),
            ) {
                if (editing) {
                    Editor(draft, !state.busy, journal::change)
                    if (editor.status != DraftStatus.NEW) {
                        TextButton(onClick = { confirm = true }, enabled = !state.busy) {
                            Text(stringResource(R.string.discard_draft), color = MaterialTheme.colorScheme.error)
                        }
                    }
                } else {
                    Text("${displayDate(draft)}   ·   ${draft.minute}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    MoodSequence(draft.moods)
                    if (draft.title.isNotEmpty()) {
                        Text(draft.title, Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.headlineLarge)
                    }
                    Text(draft.body, style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Serif))
                }
                Spacer(Modifier.height(36.dp))
            }
        }
    }
    if (confirm) DiscardDialog({ confirm = false }) {
        confirm = false
        journal.discard(draft.id)
    }
}

private fun displayDate(draft: Draft) =
    LocalDate.parse(draft.day).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

@Composable
private fun Editor(draft: Draft, enabled: Boolean, onChange: (Draft) -> Unit) {
    var showDate by remember { mutableStateOf(false) }
    var showTime by remember { mutableStateOf(false) }
    var showMoods by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val dateLabel = stringResource(R.string.dates)
        val timeLabel = stringResource(R.string.times)
        TextButton(onClick = { showDate = true }, enabled = enabled,
            modifier = Modifier.semantics { contentDescription = dateLabel }) { Text(displayDate(draft)) }
        TextButton(onClick = { showTime = true }, enabled = enabled,
            modifier = Modifier.semantics { contentDescription = timeLabel }) { Text(draft.minute) }
        OutlinedButton(onClick = { showMoods = true }, enabled = enabled) {
            Text(stringResource(if (draft.moods.isEmpty()) R.string.add_moods else R.string.moods))
        }
    }
    MoodSequence(draft.moods)
    Spacer(Modifier.height(16.dp))
    val title = stringResource(R.string.title_hint)
    val body = stringResource(R.string.body_label)
    val colors = MaterialTheme.colorScheme
    val heading = MaterialTheme.typography.headlineMedium
    val prose = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Serif)
    BasicTextField(
        value = draft.title, onValueChange = { onChange(draft.copy(title = it)) },
        singleLine = true, enabled = enabled, textStyle = heading.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = title },
        decorationBox = { field ->
            Box {
                if (draft.title.isEmpty()) Text(title, style = heading, color = colors.onSurfaceVariant)
                field()
            }
        },
    )
    HorizontalDivider(Modifier.padding(vertical = 12.dp))
    BasicTextField(
        value = draft.body, onValueChange = { onChange(draft.copy(body = it)) },
        enabled = enabled, textStyle = prose.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        modifier = Modifier.fillMaxWidth().heightIn(min = 224.dp).semantics { contentDescription = body },
        decorationBox = { field ->
            Box {
                if (draft.body.isEmpty()) Text(stringResource(R.string.body_hint),
                    style = prose, color = colors.onSurfaceVariant)
                field()
            }
        },
    )
    if (showDate) DateChooser(LocalDate.parse(draft.day), { showDate = false }) {
        showDate = false
        onChange(draft.copy(day = it.toString()))
    }
    if (showTime) TimeChooser(LocalTime.parse(draft.minute), { showTime = false }) {
        showTime = false
        onChange(draft.copy(minute = it.toString()))
    }
    if (showMoods) MoodChooser(draft.moods, { showMoods = false }) {
        onChange(draft.copy(moods = it))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeChooser(value: LocalTime, dismiss: () -> Unit, pick: (LocalTime) -> Unit) {
    val state = rememberTimePickerState(value.hour, value.minute, DateFormat.is24HourFormat(LocalContext.current))
    AlertDialog(
        onDismissRequest = dismiss,
        text = { TimeInput(state) },
        confirmButton = {
            TextButton(onClick = { pick(LocalTime.of(state.hour, state.minute)) }) {
                Text(stringResource(R.string.done))
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
fun DiscardDialog(dismiss: () -> Unit, discard: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.discard_question)) },
        text = { Text(stringResource(R.string.discard_message)) },
        confirmButton = {
            TextButton(onClick = discard) {
                Text(stringResource(R.string.discard), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.keep)) } },
    )
}
