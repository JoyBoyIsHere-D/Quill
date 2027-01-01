package dev.quill.journal

import dev.quill.journal.feature.calendar.monthGrid
import java.time.DayOfWeek
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarTest {
    @Test
    fun leapDayIsPlacedUnderThursday() {
        val february = YearMonth.of(2024, 2)
        val grid = monthGrid(february, DayOfWeek.MONDAY)
        assertEquals(february.atDay(29), grid.last()[3])
        assertEquals(null, grid.last()[4])
    }

    @Test
    fun exactFourWeeksAndSixWeekMonths() {
        assertEquals(4, monthGrid(YearMonth.of(2021, 2), DayOfWeek.MONDAY).size)
        assertEquals(6, monthGrid(YearMonth.of(2021, 5), DayOfWeek.SUNDAY).size)
    }

    @Test
    fun everyWeekStartAlignsAndShowsEachDayExactlyOnce() {
        for (start in DayOfWeek.entries) {
            for (index in 0L..47L) {
                val month = YearMonth.of(2023, 1).plusMonths(index)
                val grid = monthGrid(month, start)
                assertTrue(grid.all { it.size == 7 })
                assertEquals((1..month.lengthOfMonth()).map(month::atDay), grid.flatten().filterNotNull())
                for (row in grid) {
                    row.forEachIndexed { column, day ->
                        if (day != null) assertEquals(start.plus(column.toLong()), day.dayOfWeek)
                    }
                }
            }
        }
    }
}
