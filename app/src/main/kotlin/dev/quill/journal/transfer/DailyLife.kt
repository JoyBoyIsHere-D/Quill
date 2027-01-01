package dev.quill.journal.transfer

import android.util.JsonReader
import android.util.JsonToken
import java.io.InputStream
import java.nio.ByteBuffer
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
    return validateDaily(array, expected, digest)
}

// The picker has no trusted host. Parse the flat v1 contract strictly before using the shared validator.
internal fun readDailyFile(input: InputStream): List<DailyRecord> {
    val bytes = ByteArray(16_777_216)
    try {
        var size = 0
        while (size < bytes.size) {
            val n = input.read(bytes, size, bytes.size - size)
            if (n < 0) break
            size += n
        }
        require(input.read() == -1)
        val digest = MessageDigest.getInstance("SHA-256").apply { update(bytes, 0, size) }
            .digest().joinToString("") { "%02x".format(it) }
        val array = JSONArray()
        val keys = setOf("id", "date", "time", "title", "body", "moods", "attachments",
            "source", "sourceHeader", "moodEvidence", "moodImage")
        JsonReader(bytes.decodeToString(0, size, throwOnInvalidSequence = true).reader()).use { reader ->
            reader.beginArray()
            while (reader.hasNext()) {
                require(array.length() < 10_000)
                val item = JSONObject()
                reader.beginObject()
                while (reader.hasNext()) {
                    val name = reader.nextName()
                    require(name in keys && !item.has(name))
                    when (reader.peek()) {
                        JsonToken.NULL -> {
                            require(name == "moods" || name == "moodImage")
                            reader.nextNull()
                            item.put(name, JSONObject.NULL)
                        }
                        JsonToken.BEGIN_ARRAY -> {
                            require(name == "attachments" || name == "moods")
                            val values = JSONArray()
                            reader.beginArray()
                            while (reader.hasNext()) {
                                require(name == "moods" && values.length() < 3 && reader.peek() == JsonToken.STRING)
                                values.put(reader.nextString().also { require(it.toByteArray().size <= 256) })
                            }
                            reader.endArray()
                            item.put(name, values)
                        }
                        JsonToken.STRING -> item.put(name, reader.nextString())
                        else -> throw InvalidRecord(array.length() + 1)
                    }
                }
                reader.endObject()
                require(item.length() == keys.size && item.toString().encodeToByteArray(throwOnInvalidSequence = true).size <= 1_048_576)
                val stamp = item.getString("date") + "T" + item.getString("time")
                require(item.getString("id") == dailyId(stamp))
                array.put(item)
            }
            reader.endArray()
            require(reader.peek() == JsonToken.END_DOCUMENT)
        }
        return validateDaily(array, array.length(), digest)
    } finally {
        bytes.fill(0)
    }
}

// UUIDv5 URL namespace used by the desktop converter. This is an identifier only.
internal fun dailyId(stamp: String): String {
    val url = UUID.fromString("6ba7b811-9dad-11d1-80b4-00c04fd430c8")
    val hash = MessageDigest.getInstance("SHA-1")
    hash.update(ByteBuffer.allocate(16).putLong(url.mostSignificantBits).putLong(url.leastSignificantBits).array())
    val bytes = hash.digest("quill:DailyLife:$stamp".toByteArray())
    bytes[6] = ((bytes[6].toInt() and 15) or 80).toByte()
    bytes[8] = ((bytes[8].toInt() and 63) or 128).toByte()
    return ByteBuffer.wrap(bytes).run { UUID(long, long).toString() }
}

private fun validateDaily(array: JSONArray, expected: Int, digest: String): List<DailyRecord> {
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
