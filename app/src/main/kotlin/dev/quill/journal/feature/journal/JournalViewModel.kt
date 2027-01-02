package dev.quill.journal.feature.journal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.quill.journal.data.local.Draft
import dev.quill.journal.data.local.RevisionConflict
import dev.quill.journal.data.local.SavedEntry
import dev.quill.journal.data.repository.JournalIndex
import dev.quill.journal.data.repository.Browse
import dev.quill.journal.data.repository.Search
import dev.quill.journal.data.repository.JournalRepository
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class DraftStatus { NEW, PENDING, STORED, FAILED, CONFLICT }

data class EditorState(val draft: Draft, val status: DraftStatus = DraftStatus.NEW)

enum class FavoriteNotice { CHANGED, FAILED }

data class JournalState(
    val search: Search = Search(),
    val index: JournalIndex? = null,
    val reader: SavedEntry? = null,
    val favoriteNotice: FavoriteNotice? = null,
    val editor: EditorState? = null,
    val busy: Boolean = false,
    val unavailable: Boolean = false,
    val failed: Boolean = false,
    val authentication: Boolean = false,
    val authenticationError: Boolean = false,
)

@HiltViewModel
class JournalViewModel @Inject constructor(private val repository: JournalRepository) : ViewModel() {
    private val current = MutableStateFlow(JournalState())
    val state = current.asStateFlow()
    private var timer: Job? = null
    private var subscription: Job? = null

    private var window = Browse(YearMonth.now())

    fun search(filters: Search) = current.update { it.copy(search = filters) }

    fun browse(target: Browse) {
        if (target == window && subscription?.isActive == true) return
        window = target
        connect()
    }

    fun setAuthentication(enabled: Boolean) = runAction {
        try {
            repository.setAuthentication(enabled)
            current.update { it.copy(authentication = enabled, authenticationError = false) }
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            current.update { it.copy(authenticationError = true) }
        }
    }

    fun connect() {
        subscription?.cancel()
        val target = window
        current.update { it.copy(unavailable = false) }
        subscription = viewModelScope.launch {
            try {
                if ((target.explore as? Search)?.text?.isNotBlank() == true) delay(220)
                repository.observe(target).collect { index ->
                    if (window == target) current.update {
                        it.copy(index = index, authentication = repository.requiresAuthentication())
                    }
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                current.update { it.copy(unavailable = true) }
            }
        }
    }

    private fun runAction(block: suspend () -> Unit) {
        if (current.value.busy) return
        current.update { it.copy(busy = true, failed = false, favoriteNotice = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                val status = if (failure is RevisionConflict) DraftStatus.CONFLICT else DraftStatus.FAILED
                current.update { it.copy(editor = it.editor?.copy(status = status), failed = true) }
            } finally {
                current.update { it.copy(busy = false) }
            }
        }
    }

    fun newEntry(date: LocalDate) {
        if (!current.value.busy) {
            current.update { it.copy(editor = EditorState(Draft(day = date.toString())), failed = false) }
        }
    }

    fun read(id: String) = runAction {
        val saved = repository.read(id)
        current.update { it.copy(reader = saved) }
    }

    fun closeReader() {
        if (!current.value.busy) current.update { it.copy(reader = null, favoriteNotice = null, failed = false) }
    }

    fun setFavorite(saved: SavedEntry, value: Boolean) {
        if (current.value.reader !== saved || current.value.editor != null) return
        runAction {
            try {
                repository.setFavorite(checkNotNull(saved.content.entryId), value)
                current.update {
                    it.copy(reader = saved.copy(favorite = value), favoriteNotice = FavoriteNotice.CHANGED)
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                current.update { it.copy(favoriteNotice = FavoriteNotice.FAILED) }
            }
        }
    }

    fun edit() = runAction {
        val saved = checkNotNull(current.value.reader).content
        val pending = repository.edit(saved)
        val editor = if (pending != null) EditorState(pending, DraftStatus.STORED) else EditorState(saved)
        current.update { it.copy(editor = editor) }
    }

    fun resume(id: String) = runAction {
        val recovered = repository.resume(id)
        current.update { it.copy(editor = EditorState(recovered, DraftStatus.STORED)) }
    }

    fun change(draft: Draft) {
        if (current.value.busy || current.value.editor?.draft?.id != draft.id) return
        current.update { it.copy(editor = EditorState(draft, DraftStatus.PENDING), failed = false) }
        timer?.cancel()
        timer = viewModelScope.launch {
            delay(350)
            flush()
        }
    }

    // Only the debounce timer is cancelled. Writes which reached the repository finish in order.
    fun flush() {
        val snapshot = current.value.editor ?: return
        if (current.value.busy || snapshot.status != DraftStatus.PENDING) return
        timer?.cancel()
        viewModelScope.launch {
            val status = try {
                withContext(NonCancellable) { repository.persist(snapshot.draft) }
                DraftStatus.STORED
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                DraftStatus.FAILED
            }
            current.update {
                if (it.editor === snapshot && !it.busy) it.copy(editor = snapshot.copy(status = status)) else it
            }
        }
    }

    fun closeEditor() = runAction {
        timer?.cancel()
        val active = checkNotNull(current.value.editor)
        if (active.status in listOf(DraftStatus.PENDING, DraftStatus.FAILED)) repository.persist(active.draft)
        current.update { it.copy(editor = null) }
    }

    fun save() = runAction {
        timer?.cancel()
        val active = checkNotNull(current.value.editor)
        repository.save(active.draft, active.status == DraftStatus.CONFLICT)
        current.update { it.copy(editor = null, reader = null) }
    }

    fun discard(id: String) = runAction {
        timer?.cancel()
        repository.discard(id)
        current.update { it.copy(editor = null) }
    }
}
