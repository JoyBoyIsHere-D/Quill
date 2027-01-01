package dev.quill.journal.transfer

import dev.quill.journal.data.local.DailyOrigin
import dev.quill.journal.data.local.Entry
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

data class DailyRecord(val entry: Entry, val symbols: List<String>, val origin: DailyOrigin)

class InvalidRecord(val number: Int) : Exception("Invalid record $number")

// The desktop converter verifies the original TXT, header, evidence, UUID and icon checksums.
// Accept only its complete, byte-verified, newest-first v1 array.
fun parseDailyLife(bytes: ByteArray, expected: Int, digest: String): List<DailyRecord> {
    val actual = MessageDigest.getInstance("SHA-256").digest(bytes)
    check(actual.joinToString("") { "%02x".format(it) } == digest)
    val array = JSONArray(bytes.decodeToString(throwOnInvalidSequence = true))
    check(expected in 1..10000 && array.length() == expected)
    var previous = ""
    val ids = mutableSetOf<String>()
    val now = System.currentTimeMillis()
    return List(expected) { i ->
        try {
            val item = array.getJSONObject(i)
            fun field(name: String) = item.get(name) as String
            val id = field("id")
            val date = field("date")
            val time = field("time")
            require(field("source") == "DailyLife" && UUID.fromString(id).version() == 5 && ids.add(id))
            require(LocalDate.parse(date).toString() == date && time.length == 5 && LocalTime.parse(time).toString() == time)
            val stamp = "${date}T$time"
            require(i == 0 || stamp < previous)
            previous = stamp
            require(field("title").isNotBlank() && field("sourceHeader").isNotBlank())
            require(field("moodEvidence").isNotBlank() && item.getJSONArray("attachments").length() == 0)
            val symbols = if (item.get("moods") == JSONObject.NULL) {
                require(item.get("moodImage") == JSONObject.NULL)
                emptyList()
            } else {
                val moods = item.getJSONArray("moods")
                require(moods.length() in 1..3 && field("moodImage") == "icons/${date}_${time.replace(":", "")}.png")
                List(moods.length()) { (moods.get(it) as String).also { symbol -> require(symbol.isNotBlank()) } }
            }
            val entry = Entry(id, date, time, null, field("title"), field("body"), 1, now, now)
            DailyRecord(entry, symbols, DailyOrigin(id, digest, i + 1, item.toString()))
        } catch (_: Exception) {
            throw InvalidRecord(i + 1)
        }
    }
}
