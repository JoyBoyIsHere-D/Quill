package dev.quill.journal.feature.settings

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.quill.journal.R
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date

@Composable
fun BackupScreen(model: BackupViewModel, close: () -> Unit) {
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        model.select(BackupAction.CREATE, it)
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        model.select(BackupAction.RESTORE, it)
    }
    val compare = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        model.select(BackupAction.COMPARE, it)
    }
    val time by model.lastVerified.collectAsStateWithLifecycle()
    val pending by model.pending.collectAsStateWithLifecycle()
    val action = model.action
    val counts = model.counts
    val review = model.review
    val scroll = rememberScrollState()
    LaunchedEffect(action, counts, review, model.busy, model.message) { scroll.scrollTo(0) }
    val exit = {
        if (!model.busy) {
            model.reset()
            if (action == null && review == null) close()
        }
    }
    BackHandler(onBack = exit)
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().imePadding().verticalScroll(scroll).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.backup_settings), style = MaterialTheme.typography.headlineMedium)
            when {
                model.busy -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(if (counts == null) R.string.operation_busy else R.string.restore_busy))
                    if (counts == null && review == null && action != BackupAction.AUTOMATIC) {
                        TextButton(onClick = model::cancel) { Text(stringResource(R.string.cancel)) }
                    }
                }
                review != null -> {
                    Text(stringResource(R.string.daily_summary, review.total, review.previous, review.repeats, review.conflicts))
                    if (review.canImport) {
                        Text(stringResource(R.string.daily_confirm))
                        Button(onClick = model::importReviewed) { Text(stringResource(R.string.daily_accept)) }
                    } else {
                        Text(stringResource(if (review.exact) R.string.daily_repeat else R.string.daily_conflict))
                        review.firstConflict?.let { Text(stringResource(R.string.daily_first, it)) }
                    }
                }
                counts != null -> {
                    Text(stringResource(R.string.restore_preview, counts.entries, counts.moods, counts.drafts, counts.origins))
                    Button(onClick = model::confirm) { Text(stringResource(R.string.restore_confirm)) }
                }
                action != null -> PasswordForm(action, model::submit)
                else -> {
                    if (pending) Text(stringResource(R.string.restore_interrupted), color = MaterialTheme.colorScheme.error)
                    model.message?.let { Text(stringResource(it), style = MaterialTheme.typography.titleMedium) }
                    val label = time?.let { DateFormat.getDateTimeInstance().format(Date(it)) }
                    Text(if (label == null) stringResource(R.string.backup_never)
                        else stringResource(R.string.backup_last, label))
                    Text(stringResource(R.string.backup_detail))
                    Button(onClick = { create.launch("Quill-${LocalDate.now()}.quill") }) {
                        Text(stringResource(R.string.backup_create))
                    }
                    HorizontalDivider()
                    Text(stringResource(R.string.restore_detail))
                    OutlinedButton(onClick = { restore.launch(arrayOf("*/*")) }) {
                        Text(stringResource(R.string.backup_restore))
                    }
                    OutlinedButton(onClick = { compare.launch(arrayOf("*/*")) }) {
                        Text(stringResource(R.string.backup_compare))
                    }
                    ScheduleControls(model)
                    TransferControls(model)
                }
            }
            if (!model.busy) TextButton(onClick = exit) {
                Text(stringResource(if (action == null && review == null) R.string.done else R.string.cancel))
            }
        }
    }
}

@Composable
private fun PasswordForm(action: BackupAction, submit: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        onPauseOrDispose { visible = false }
    }
    val creating = action == BackupAction.CREATE || action == BackupAction.AUTOMATIC
    if (action == BackupAction.AUTOMATIC) Text(stringResource(R.string.automatic_warning))
    Text(stringResource(if (creating) R.string.backup_warning else R.string.backup_prompt))
    PasswordField(password, R.string.backup_password, visible) { password = it }
    val matches = confirmation == password
    if (creating) {
        PasswordField(confirmation, R.string.backup_repeat, visible,
            matches = matches.takeIf { confirmation.isNotEmpty() }) { confirmation = it }
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(visible, role = Role.Checkbox) { visible = it },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = visible, onCheckedChange = null)
        Text(stringResource(R.string.show_passphrase), Modifier.padding(start = 12.dp))
    }
    val allowed = password.isNotBlank() && (!creating || (password.length >= 12 && matches))
    Button(enabled = allowed, onClick = { submit(password) }) {
        Text(stringResource(when (action) {
            BackupAction.CREATE -> R.string.backup_create
            BackupAction.AUTOMATIC -> R.string.automatic_confirm
            BackupAction.RESTORE -> R.string.backup_preview
            BackupAction.COMPARE -> R.string.backup_compare
        }))
    }
}

@Composable
private fun PasswordField(
    value: String, label: Int, visible: Boolean, matches: Boolean? = null, change: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val green = if (scheme.surface.luminance() > 0.5f) Color(0xFF186B35) else Color(0xFF83DB9C)
    OutlinedTextField(
        value = value, onValueChange = { if (it.length <= 1024) change(it) },
        label = { Text(stringResource(label)) }, singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        isError = matches == false,
        colors = if (matches == true) OutlinedTextFieldDefaults.colors(
            focusedBorderColor = green, unfocusedBorderColor = green,
            focusedLabelColor = green, unfocusedLabelColor = green,
        ) else OutlinedTextFieldDefaults.colors(),
        supportingText = if (matches == null) null else ({
            Text(
                stringResource(if (matches) R.string.passphrases_match else R.string.passphrases_differ),
                color = if (matches) green else scheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth(),
    )
}
