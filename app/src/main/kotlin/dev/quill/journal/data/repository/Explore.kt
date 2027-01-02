package dev.quill.journal.data.repository

import dev.quill.journal.data.local.ActivityRow
import dev.quill.journal.data.local.Summary
import java.time.LocalDate

sealed interface Explore

// null selects every mood. An empty string selects entries with no mood rows.
data class Search(
    val text: String = "",
    val from: LocalDate? = null,
    val through: LocalDate? = null,
    val mood: String? = null,
    val favoritesOnly: Boolean = false,
) : Explore

data class Insights(val year: Int? = null) : Explore

// Kotlin supports case-insensitive Unicode matching beyond SQLite's ASCII lower().
internal fun Summary.match(text: String): Summary? {
    val hit = excerpt.indexOf(text, ignoreCase = true)
    if (hit < 0 && !title.contains(text, ignoreCase = true)) return null
    val start = (hit - 18).coerceAtLeast(0).let {
        if (it > 0 && excerpt[it].isLowSurrogate()) it - 1 else it
    }
    val end = (start + 160).coerceAtMost(excerpt.length).let {
        if (it < excerpt.length && excerpt[it].isLowSurrogate()) it - 1 else it
    }
    return copy(excerpt = (if (start > 0) "…" else "") + excerpt.substring(start, end).replace('\n', ' '))
}

data class Statistics(
    val years: List<Int>,
    val total: Int,
    val days: Int,
    val longestStreak: Int,
    val frequency: Map<Int, Int>,
    val moods: Map<String, Int>,
)

internal fun statistics(rows: List<ActivityRow>, year: Int?): Statistics {
    // The DAO supplies one row for each distinct (entry, symbol), including null.
    val years = sortedSetOf<Int>()
    val entries = mutableSetOf<String>()
    val days = sortedSetOf<LocalDate>()
    val frequency = mutableMapOf<Int, Int>()
    val moods = mutableMapOf<String, Int>()
    for (row in rows) {
        val date = LocalDate.parse(row.day)
        years.add(date.year)
        if (year != null && year != date.year) continue
        val symbol = row.symbol.orEmpty()
        moods[symbol] = moods.getOrDefault(symbol, 0) + 1
        if (entries.add(row.id)) {
            days.add(date)
            val period = if (year == null) date.year else date.monthValue
            frequency[period] = frequency.getOrDefault(period, 0) + 1
        }
    }
    var previous: LocalDate? = null
    var streak = 0
    var longest = 0
    for (day in days) {
        streak = if (previous?.plusDays(1) == day) streak + 1 else 1
        longest = maxOf(longest, streak)
        previous = day
    }
    val newestFirst = years.toList().reversed()
    val periods = if (year == null) newestFirst else (1..12).toList()
    return Statistics(newestFirst, entries.size, days.size, longest,
        periods.associateWith { frequency[it] ?: 0 },
        moods.entries.sortedByDescending { it.value }.associate { it.toPair() })
}
