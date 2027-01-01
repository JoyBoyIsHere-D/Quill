package dev.quill.journal.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.map

enum class ThemeMode {
    SYSTEM, LIGHT, DARK;

    fun isDark(systemDark: Boolean) = this == DARK || (this == SYSTEM && systemDark)
}

private val Context.settings by preferencesDataStore("appearance")

class AppearancePreferences @Inject constructor(@ApplicationContext context: Context) {
    private val store = context.settings
    private val theme = stringPreferencesKey("theme")

    val mode = store.data.map { data ->
        ThemeMode.entries.find { it.name == data[theme] } ?: ThemeMode.SYSTEM
    }

    suspend fun save(mode: ThemeMode) {
        store.edit { it[theme] = mode.name }
    }
}
