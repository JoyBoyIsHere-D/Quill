package dev.quill.journal.feature.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.quill.journal.R
import dev.quill.journal.transfer.ExportFormat
import java.time.LocalDate

@Composable
internal fun TransferControls(model: BackupViewModel) {
    val txt = rememberLauncherForActivityResult(CreateDocument("text/plain")) { model.export(ExportFormat.TXT, it) }
    val json = rememberLauncherForActivityResult(CreateDocument("application/json")) { model.export(ExportFormat.JSON, it) }
    val daily = rememberLauncherForActivityResult(OpenDocument(), model::inspect)
    var warning by remember { mutableStateOf<ExportFormat?>(null) }
    HorizontalDivider()
    Text(stringResource(R.string.export_heading), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.export_detail))
    for (format in ExportFormat.entries) {
        OutlinedButton(onClick = { warning = format }) { Text(stringResource(R.string.export_format, format.name)) }
    }
    warning?.let { format ->
        AlertDialog(
            onDismissRequest = { warning = null },
            title = { Text(stringResource(R.string.export_warning)) },
            text = { Text(stringResource(R.string.export_risk)) },
            confirmButton = {
                TextButton(onClick = {
                    warning = null
                    val name = "Quill-${LocalDate.now()}"
                    if (format == ExportFormat.TXT) txt.launch("$name.txt") else json.launch("$name.json")
                }) { Text(stringResource(R.string.export_choose)) }
            },
            dismissButton = { TextButton(onClick = { warning = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    HorizontalDivider()
    Text(stringResource(R.string.daily_heading), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.daily_detail))
    OutlinedButton(onClick = { daily.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.daily_review)) }
}

@Composable
internal fun ScheduleControls(model: BackupViewModel) {
    val settings by model.settings.collectAsStateWithLifecycle()
    val folder = rememberLauncherForActivityResult(OpenDocumentTree()) { model.select(BackupAction.AUTOMATIC, it) }
    val permission = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        if (granted) model.configure { it.copy(reminders = true) } else model.denied()
    }
    HorizontalDivider()
    Text(stringResource(R.string.schedule_heading), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.schedule_detail))
    Row {
        for (days in listOf(1, 7)) {
            FilterChip(
                selected = settings.days == days,
                onClick = { model.configure { it.copy(days = days) } },
                label = { Text(stringResource(if (days == 1) R.string.every_day else R.string.every_week)) },
            )
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        val label = stringResource(R.string.reminders)
        Text(label, Modifier.weight(1f))
        Switch(
            checked = settings.reminders,
            onCheckedChange = { enabled ->
                if (enabled && Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                else model.configure { it.copy(reminders = enabled) }
            },
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
    if (settings.failed) Text(stringResource(R.string.automatic_failed), color = MaterialTheme.colorScheme.error)
    if (settings.folder == null) {
        OutlinedButton(onClick = { folder.launch(null) }) { Text(stringResource(R.string.automatic_setup)) }
    } else {
        Text(stringResource(R.string.automatic_status))
        OutlinedButton(onClick = {
            model.configure { it.copy(folder = null, secret = null, failed = false) }
        }) { Text(stringResource(R.string.automatic_disable)) }
    }
}
