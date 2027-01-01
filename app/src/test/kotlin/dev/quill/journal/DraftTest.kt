package dev.quill.journal

import dev.quill.journal.data.local.Draft
import org.junit.Assert.*
import org.junit.Test

class DraftTest {
    @Test
    fun sameMinuteIsIndependentOfIdentity() {
        val first = Draft(day = "2026-11-01", minute = "01:30", zone = null)
        val second = Draft(day = first.day, minute = first.minute, zone = null)
        assertNotEquals(first.id, second.id)
        assertNull(first.copy(body = "Changed").zone)
        assertEquals(first.id, first.copy(title = "Title").id)
    }

    @Test
    fun emptyWhitespaceCannotBeSavedAsAnEntry() {
        val blank = Draft(title = "  ", body = "\n\t")
        assertFalse(blank.hasContent)
        assertTrue(blank.copy(body = "  one\n").hasContent)
        assertTrue(blank.copy(title = "Title").hasContent)
        assertTrue(blank.copy(moods = listOf("😌")).hasContent)
    }
}
