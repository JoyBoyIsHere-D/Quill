package dev.quill.journal

import dev.quill.journal.backup.automaticDue
import dev.quill.journal.data.preferences.Schedule
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class BackupScheduleTest {
    @Test
    fun immediateDispatchDoesNotDuplicateSetupOrReconfiguredBackup() {
        val now = 1000L
        val daily = Schedule(days = 1, folder = "synthetic", lastAutomatic = now)
        assertFalse(Schedule().automaticDue(now))
        assertFalse(daily.automaticDue(now))
        assertFalse(daily.copy(reminders = true).automaticDue(now + 5000))
        assertTrue(daily.automaticDue(now + TimeUnit.HOURS.toMillis(23)))
        val weekly = daily.copy(days = 7)
        assertFalse(weekly.automaticDue(now + TimeUnit.DAYS.toMillis(6)))
        assertTrue(weekly.automaticDue(now + TimeUnit.DAYS.toMillis(7)))
        assertTrue(weekly.automaticDue(now - 1))
    }
}
