package dev.quill.journal.feature.calendar

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

fun monthGrid(month: YearMonth, weekStart: DayOfWeek): List<List<LocalDate?>> {
    val offset = Math.floorMod(month.atDay(1).dayOfWeek.value - weekStart.value, 7)
    val weeks = (offset + month.lengthOfMonth() + 6) / 7
    return List(weeks * 7) { index ->
        val day = index - offset + 1
        if (month.isValidDay(day)) month.atDay(day) else null
    }.chunked(7)
}
