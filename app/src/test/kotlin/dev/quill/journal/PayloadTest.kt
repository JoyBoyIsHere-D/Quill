package dev.quill.journal

import dev.quill.journal.backup.*
import java.io.*
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class PayloadTest {
    private val id = UUID.randomUUID().toString()

    private fun payload(
        entries: Int = 1, parent: String = id, position: Int = 0, day: String = "2024-02-29",
        favorite: Int? = null,
    ): ByteArray = ByteArrayOutputStream().also {
        with(DataOutputStream(it)) {
            fun text(s: String) {
                val bytes = s.encodeToByteArray()
                writeInt(bytes.size)
                write(bytes)
            }
            writeInt(entries)
            writeInt(1)
            writeInt(0)
            writeInt(0)
            repeat(entries) {
                text(id)
                text(day)
                text("13:02")
                writeInt(-1)
                text("")
                text(" 🌱\n\t ")
                writeLong(3)
                writeLong(101)
                writeLong(102)
                if (favorite != null) writeByte(favorite)
            }
            text(parent)
            writeInt(position)
            text("✌🏻")
        }
    }.toByteArray()

    @Test
    fun requiresCompleteCanonicalSections() {
        val data = payload()
        assertEquals(BackupCounts(1, 1, 0, 0), readPayload(data.inputStream(), 1).counts)
        for (bad in listOf(
            payload(entries = 2), payload(parent = UUID.randomUUID().toString()), payload(position = 1),
            payload(day = "2023-02-29"), data + 0, data.copyOf(data.size - 1),
            data.clone().apply { this[0] = 127 }, data.clone().apply { this[16] = 127 },
            data.clone().apply { this[lastIndex] = -1 },
        )) {
            assertThrows(Exception::class.java) { readPayload(bad.inputStream(), 1) }
        }
    }

    @Test
    fun legacySnapshotsMatchOnlyUnstarredEntries() {
        val old = readPayload(payload().inputStream(), 1)
        fun current(value: Int) = readPayload(payload(favorite = value).inputStream(), 2)
        assertTrue(old.matches(current(0)))
        assertFalse(old.matches(current(1)))
        assertThrows(IllegalArgumentException::class.java) { current(2) }
        assertThrows(IllegalArgumentException::class.java) { current(255) }
        assertThrows(Exception::class.java) { readPayload(payload().inputStream(), 2) }
        assertThrows(UnsupportedArchive::class.java) { readPayload(payload().inputStream(), 3) }
    }

    @Test
    fun stopsOnCancellationOrProviderFailure() {
        val source = ByteArray(100_000)
        val sink = ByteArrayOutputStream()
        assertThrows(InterruptedIOException::class.java) {
            source.inputStream().copyArchive(sink) { if (sink.size() > 0) throw InterruptedIOException() }
        }
        assertTrue(sink.size() in 1 until source.size)
        assertThrows(IOException::class.java) {
            source.inputStream().copyArchive(object : OutputStream() {
                override fun write(b: Int) = throw IOException()
            })
        }
    }
}
