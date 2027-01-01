package dev.quill.journal

import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.quill.journal.feature.journal.JournalViewModel
import dev.quill.journal.feature.settings.AppearanceViewModel
import dev.quill.journal.feature.settings.BackupViewModel
import dev.quill.journal.ui.theme.QuillTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val appearance by viewModels<AppearanceViewModel>()
    private val journal by viewModels<JournalViewModel>()
    private val backup by viewModels<BackupViewModel>()

    override fun onResume() {
        super.onResume()
        // A recent device unlock can make the existing Keystore key available again.
        if (journal.state.value.unavailable) journal.connect()
    }

    override fun onStop() {
        journal.flush()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent {
            val mode by appearance.mode.collectAsStateWithLifecycle()
            val dark = mode.isDark(isSystemInDarkTheme())
            LaunchedEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
                else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            QuillTheme(dark) {
                QuillApp(mode, appearance::select, appearance.errors, journal, backup)
            }
        }
    }
}
