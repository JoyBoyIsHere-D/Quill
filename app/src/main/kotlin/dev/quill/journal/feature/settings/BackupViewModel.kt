package dev.quill.journal.feature.settings

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.quill.journal.R
import dev.quill.journal.backup.*
import dev.quill.journal.data.preferences.BackupPreferences
import dev.quill.journal.data.preferences.Schedule
import dev.quill.journal.transfer.*
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

enum class BackupAction { CREATE, RESTORE, COMPARE, AUTOMATIC }

@HiltViewModel
class BackupViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val recovery: Recovery,
    private val preferences: BackupPreferences,
    private val schedule: BackupSchedule,
    private val portability: Portability,
) : ViewModel() {
    private val resolver = context.contentResolver
    val lastVerified = preferences.lastVerified.catch { emit(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val settings = preferences.schedule.catch { emit(Schedule()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Schedule())
    val pending = preferences.restorePending.catch { emit(false) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    var review by mutableStateOf<DailyReview?>(null)
        private set
    var exporting by mutableStateOf<ExportFormat?>(null)
        private set
    private var importing = false

    fun configure(change: (Schedule) -> Schedule) = runOperation {
        schedule.configure(change)
        message = R.string.schedule_saved
    }

    fun denied() { message = R.string.reminders_denied }

    fun export(format: ExportFormat, uri: Uri?) {
        if (busy || uri == null || uri.scheme != "content") return
        exporting = format
        runOperation {
            portability.export(format, { checkNotNull(resolver.openOutputStream(uri, "w")) },
                { checkNotNull(resolver.openInputStream(uri)) })
            message = R.string.export_verified
        }
    }

    fun inspect(uri: Uri?) {
        if (busy || uri == null || uri.scheme != "content") return
        importing = true
        runOperation { review = portability.inspect { checkNotNull(resolver.openInputStream(uri)) } }
    }

    fun importReviewed() {
        val ready = review ?: return
        runOperation {
            portability.accept(ready)
            message = R.string.daily_added
        }
    }

    var action by mutableStateOf<BackupAction?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<Int?>(null)
        private set
    var counts by mutableStateOf<BackupCounts?>(null)
        private set
    private var preview: Preview? = null
    private var document: Uri? = null
    private var job: Job? = null

    fun select(mode: BackupAction, uri: Uri?) {
        if (busy || uri == null) return
        reset()
        if (uri.scheme != "content") {
            message = R.string.backup_provider_error
            return
        }
        document = uri
        action = mode
    }

    fun reset() {
        if (busy) return
        preview?.close()
        preview = null
        counts = null
        review = null
        importing = false
        exporting = null
        document = null
        action = null
        message = null
    }

    fun cancel() {
        if (counts == null && review == null && action != BackupAction.AUTOMATIC) job?.cancel()
    }

    private fun runOperation(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        job = viewModelScope.launch {
            try {
                block()
            } catch (failure: Exception) {
                message = when (failure) {
                    is CancellationException -> R.string.backup_cancelled
                    is android.database.sqlite.SQLiteFullException -> R.string.backup_full
                    is JournalOccupied -> R.string.restore_occupied
                    is VerificationPending -> R.string.restore_pending
                    is UnsupportedArchive -> R.string.backup_version
                    is ArchiveTooLarge -> R.string.backup_size
                    else -> when {
                        generateSequence(failure as Throwable) { it.cause }.any {
                            it is android.system.ErrnoException && it.errno == android.system.OsConstants.ENOSPC
                        } -> R.string.backup_full
                        exporting != null -> R.string.export_error
                        importing -> R.string.daily_error
                        action == BackupAction.AUTOMATIC || action == null -> R.string.schedule_error
                        counts != null -> R.string.restore_failed
                        action == BackupAction.CREATE -> R.string.backup_provider_error
                        else -> R.string.backup_invalid
                    }
                }
            } finally {
                busy = false
                if (message != null) {
                    val result = message
                    reset()
                    message = result
                }
            }
        }
    }

    fun submit(passphrase: String) {
        val uri = document ?: return
        val mode = action ?: return
        if (counts != null || busy) return
        runOperation {
            val password = passphrase.encodeToByteArray(throwOnInvalidSequence = true)
            try {
                val source = { checkNotNull(resolver.openInputStream(uri)) }
                when (mode) {
                    BackupAction.AUTOMATIC -> {
                        schedule.enable(uri, password)
                        message = R.string.automatic_enabled
                    }
                    BackupAction.CREATE -> {
                        recovery.backup(password, {
                            // Refuse any provider returning an existing, nonempty document.
                            source().use { check(it.read() == -1) }
                            checkNotNull(resolver.openOutputStream(uri, "w"))
                        }, source)
                        message = try {
                            preferences.recordVerified()
                            R.string.backup_verified
                        } catch (_: java.io.IOException) {
                            R.string.backup_time_failed
                        }
                    }
                    BackupAction.RESTORE -> {
                        val ready = recovery.preview(password, source)
                        preview = ready
                        counts = ready.counts
                    }
                    BackupAction.COMPARE -> {
                        message = if (recovery.compare(password, source)) {
                            preferences.markRestorePending(false)
                            R.string.backup_matches
                        } else R.string.backup_different
                    }
                }
            } finally {
                password.fill(0)
                document = null
            }
        }
    }

    fun confirm() {
        val ready = preview ?: return
        runOperation {
            preferences.markRestorePending(true)
            try {
                recovery.restore(ready)
            } catch (occupied: JournalOccupied) {
                preferences.markRestorePending(false)
                throw occupied
            }
            preferences.markRestorePending(false)
            message = R.string.restore_verified
        }
    }

    override fun onCleared() {
        if (!busy) preview?.close()
    }
}
