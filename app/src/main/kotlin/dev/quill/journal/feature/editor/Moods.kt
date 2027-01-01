package dev.quill.journal.feature.editor

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.quill.journal.R

private val palette = listOf("😊", "🥰", "😌", "🥳", "😎", "🤔", "😐", "😴", "😔", "😢", "😟", "😠")

@Composable
fun MoodSequence(moods: List<String>) {
    if (moods.isEmpty()) return
    FlowRow(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        moods.forEachIndexed { index, symbol ->
            val description = stringResource(R.string.mood_position, index + 1, symbol)
            Text(symbol, Modifier.semantics { contentDescription = description },
                style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
fun MoodChooser(moods: List<String>, dismiss: () -> Unit, change: (List<String>) -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.moods)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.pick_moods))
                MoodSequence(moods)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (palette + moods).distinct().forEach { symbol ->
                        val position = moods.indexOf(symbol)
                        val description = if (position < 0) symbol
                            else stringResource(R.string.mood_remove, position + 1, symbol)
                        FilterChip(
                            selected = position >= 0,
                            onClick = { change(if (position < 0) moods + symbol else moods - symbol) },
                            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = description },
                            label = { Text(symbol, style = MaterialTheme.typography.titleLarge) },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.done)) } },
    )
}
