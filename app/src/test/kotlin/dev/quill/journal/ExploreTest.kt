package dev.quill.journal

import dev.quill.journal.data.local.ActivityRow
import dev.quill.journal.data.local.Summary
import dev.quill.journal.data.repository.match
import dev.quill.journal.data.repository.statistics
import org.junit.Assert.*
import org.junit.Test

class ExploreTest {
    @Test
    fun literalUnicodeSearchIncludesLateMatchesAndBoundsPreviews() {
        val row = Summary("a", "2020-01-01", "11:11", "Café", "x".repeat(500) + "Été%_" +
            "z".repeat(400), emptyList(), favorite = true)
        assertTrue(row.match("été%_")!!.favorite)
        assertTrue(row.match("CAFÉ")!!.excerpt.length <= 160)
        assertTrue(row.match("été%_")!!.excerpt.contains("Été%_"))
        assertNull(row.match("x%z"))
    }

    @Test
    fun daysAndMoodsAreIndependentOfEntryCount() {
        val rows = listOf(
            ActivityRow("a", "2024-01-01", "A"),
            ActivityRow("b", "2023-12-31", "A"),
            ActivityRow("a", "2024-01-01", "B"),
            ActivityRow("c", "2024-01-01", null),
            ActivityRow("d", "2024-02-29", "B"),
        )
        val all = statistics(rows, null)
        assertEquals(4, all.total)
        assertEquals(3, all.days)
        assertEquals(2, all.longestStreak)
        assertEquals(mapOf(2024 to 3, 2023 to 1), all.frequency)
        assertEquals(mapOf("A" to 2, "B" to 2, "" to 1), all.moods)
        val year = statistics(rows, 2024)
        assertEquals(1, year.longestStreak)
        assertEquals(listOf(2, 1, 0), year.frequency.values.take(3))
        assertEquals(0, statistics(emptyList(), null).longestStreak)
    }
}
