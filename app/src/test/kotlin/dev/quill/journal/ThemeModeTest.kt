package dev.quill.journal

import dev.quill.journal.data.preferences.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeModeTest {
    @Test
    fun onlySystemFollowsTheDevice() {
        for (dark in listOf(false, true)) {
            assertEquals(dark, ThemeMode.SYSTEM.isDark(dark))
            assertEquals(false, ThemeMode.LIGHT.isDark(dark))
            assertEquals(true, ThemeMode.DARK.isDark(dark))
        }
    }
}
