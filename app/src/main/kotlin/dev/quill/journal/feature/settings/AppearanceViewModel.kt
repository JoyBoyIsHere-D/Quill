package dev.quill.journal.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.quill.journal.data.preferences.AppearancePreferences
import dev.quill.journal.data.preferences.ThemeMode
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.retry
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class AppearanceViewModel @Inject constructor(
    private val preferences: AppearancePreferences,
) : ViewModel() {
    private val failures = Channel<Unit>(Channel.CONFLATED)
    val errors = failures.receiveAsFlow()
    val mode = preferences.mode.retry(1) { it is IOException }.catch { cause ->
        if (cause !is IOException) throw cause
        failures.trySend(Unit)
        emit(ThemeMode.SYSTEM)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ThemeMode.SYSTEM)

    fun select(mode: ThemeMode) {
        viewModelScope.launch {
            try {
                preferences.save(mode)
            } catch (_: IOException) {
                failures.trySend(Unit)
            }
        }
    }
}
