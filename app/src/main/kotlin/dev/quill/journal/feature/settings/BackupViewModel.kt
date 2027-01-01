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
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

enum class BackupAction { CREATE, RESTORE, COMPARE }

@HiltViewModel
class BackupViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val recovery: Recovery,
    private val preferences: BackupPreferences,
) : ViewModel() {
    private val resolver = context.contentResolver
    val lastVerified = preferences.lastVerified.catch { emit(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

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
        document = null
        action = null
        message = null
    }

    fun cancel() {
        if (counts == null) job?.cancel()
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
                    is JournalOccupied -> R.string.restore_occupied
                    is VerificationPending -> R.string.restore_pending
                    is UnsupportedArchive -> R.string.backup_version
                    is ArchiveTooLarge -> R.string.backup_size
                    else -> when {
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
                        message = if (recovery.compare(password, source)) R.string.backup_matches
                            else R.string.backup_different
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
            recovery.restore(ready)
            message = R.string.restore_verified
        }
    }

    override fun onCleared() {
        if (!busy) preview?.close()
    }
}
