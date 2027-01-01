package dev.quill.journal.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.booleanPreferencesKey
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

data class Schedule(
    val days: Int = 7,
    val reminders: Boolean = false,
    val folder: String? = null,
    val secret: String? = null,
    val failed: Boolean = false,
    val lastAutomatic: Long? = null,
)

class BackupPreferences @Inject constructor(@ApplicationContext context: Context) {
    private val store = context.settings
    private val verified = longPreferencesKey("verified_backup")
    private val pending = booleanPreferencesKey("restore_unverified")
    val restorePending = store.data.map { it[pending] == true }

    suspend fun markRestorePending(value: Boolean) {
        store.edit { it[pending] = value }
    }
    val lastVerified = store.data.map { it[verified] }
    private val days = intPreferencesKey("schedule_days")
    private val reminders = booleanPreferencesKey("reminders")
    private val folder = stringPreferencesKey("backup_folder")
    private val secret = stringPreferencesKey("wrapped_backup_password")
    private val failed = booleanPreferencesKey("automatic_failure")
    private val lastAutomatic = longPreferencesKey("last_automatic")
    val schedule = store.data.map {
        Schedule(it[days] ?: 7, it[reminders] ?: false, it[folder], it[secret], it[failed] ?: false, it[lastAutomatic])
    }

    suspend fun update(value: Schedule) {
        store.edit {
            it[days] = value.days
            it[reminders] = value.reminders
            it[failed] = value.failed
            if (value.folder == null || value.lastAutomatic == null) it.remove(lastAutomatic)
            else it[lastAutomatic] = value.lastAutomatic
            if (value.folder == null) it.remove(folder) else it[folder] = value.folder
            if (value.secret == null) it.remove(secret) else it[secret] = value.secret
        }
    }

    suspend fun recordVerified() {
        store.edit { it[verified] = System.currentTimeMillis() }
    }
}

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
