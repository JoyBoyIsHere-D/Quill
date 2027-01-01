package dev.quill.journal

import androidx.test.platform.app.InstrumentationRegistry
import dev.quill.journal.backup.*
import dev.quill.journal.data.local.*
import dev.quill.journal.data.repository.JournalRepository
import dev.quill.journal.transfer.DailyRecord
import java.io.*
import java.security.SecureRandom
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecoveryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val password = "synthetic 🔑 passphrase".encodeToByteArray()
    private val sample = Draft(
        day = "2024-02-29", minute = "03:47", zone = null, title = "   雪  ",
        body = "  line\r\n\t\n" + "🌱".repeat(256) + " ending\n", moods = listOf("✌🏻", "🌧️"),
    )

    private fun isolated(block: (JournalDatabase) -> Unit) {
        val name = "recovery-${UUID.randomUUID()}.db"
        val db = EncryptedStorage.open(context, name, ByteArray(32).also { SecureRandom().nextBytes(it) })
        try {
            block(db)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun badFilesAndFailedActivationLeaveJournalIntact() {
        val file = File.createTempFile("test", ".quill", context.cacheDir)
        try {
            isolated { db ->
                val dao = db.journal()
                val cipher = Archive.create(password)
                val empty = cipher.write(file, dao)
                assertTrue(empty.matches(cipher.read(file)))
                db.restore(Preview(file, cipher, empty))
                dao.writeDraft(sample)
                dao.commit(sample.id)
                val expected = cipher.write(file, dao)
                val bytes = file.readBytes()
                assertFalse(bytes.decodeToString().contains("ending"))
                assertThrows(Exception::class.java) { Archive.open(file, "wrong".toByteArray()).read(file) }
                for (bad in listOf(bytes.copyOf(bytes.size - 1), bytes + 0, bytes.clone().apply {
                    this[lastIndex] = (last().toInt() xor 1).toByte()
                })) {
                    file.writeBytes(bad)
                    assertThrows(Exception::class.java) { cipher.read(file) }
                }
                file.writeBytes(bytes.clone().apply { this[5] = 127 })
                assertThrows(UnsupportedArchive::class.java) { Archive.open(file, password) }
                file.writeBytes(bytes)
                val preview = Preview(file, cipher, cipher.read(file))
                isolated { target ->
                    val dest = target.journal()
                    dest.writeDraft(sample)
                    assertThrows(JournalOccupied::class.java) { target.restore(preview) }
                    assertEquals(sample, dest.draft(sample.id))
                    dest.discard(sample.id)
                    val sql = target.openHelper.writableDatabase
                    sql.execSQL("CREATE TRIGGER fail BEFORE INSERT ON entry_mood BEGIN SELECT RAISE(ABORT, 'test'); END")
                    assertThrows(Exception::class.java) { target.restore(preview) }
                    assertTrue(dest.countsForBackup().empty)
                    sql.execSQL("DROP TRIGGER fail")
                    target.restore(preview)
                    assertTrue(expected.matches(dest.fingerprint()))
                    assertThrows(JournalOccupied::class.java) { target.restore(preview) }
                }
                assertTrue(expected.matches(dao.fingerprint()))
            }
        } finally {
            file.delete()
        }
    }

    private fun id(n: Int) = UUID(0, n.toLong()).toString()
    private fun record(n: Int): DailyRecord {
        val e = Entry(id(n), sample.day, sample.minute, null, "Item $n", sample.body, 1, n.toLong(), 9999)
        val original = """{"id":"${e.id}","title":"Item $n","source":"DailyLife"}"""
        return DailyRecord(e, if (n % 2 == 0) sample.moods else emptyList(), DailyOrigin(e.id, "a".repeat(64), n, original))
    }

    // Explicit two-AVD rehearsal only. Run each step in a separate instrumentation process.
    @Test
    fun portableRecovery() = runBlocking {
        val step = InstrumentationRegistry.getArguments().getString("recoveryStep")
        assumeTrue(step in listOf("export", "restore", "reopen"))
        val storage = EncryptedStorage(context)
        val dao = storage.connect()
        val recovery = Recovery(context, JournalRepository(storage))
        val file = File(context.getExternalFilesDir(null), "synthetic.quill")
        val records = (1..2300).map(::record)
        val native = Entry(id(3000), sample.day, sample.minute, "Unknown/Synthetic", "", sample.body, 5, 12, 34)
        val pending = sample.copy(id = id(3001), entryId = native.id, baseRevision = 4, updatedAt = 45)
        val draft = sample.copy(id = id(3002), entryId = null, baseRevision = null, updatedAt = 67)
        val expected = BackupCounts(2301, 2300, 2, 2300)
        when (step) {
            "export" -> {
                check(dao.countsForBackup().empty && !file.exists())
                assertEquals(records.size, dao.importDaily(records))
                dao.insertEntry(native)
                dao.writeDraft(pending)
                dao.writeDraft(draft)
                dao.writeDraft(dao.read(id(1)).copy(body = "local change"))
                dao.commit(checkNotNull(dao.pendingEdit(id(1))).id)
                val before = dao.fingerprint()
                assertEquals(expected, recovery.backup(password, file::outputStream, file::inputStream))
                assertTrue(file.length() > 1 shl 20)
                val good = file.readBytes()
                val failed = runCatching {
                    recovery.backup(password, { ByteArrayOutputStream() }, { throw IOException() })
                }
                assertTrue(failed.isFailure)
                assertArrayEquals(good, file.readBytes())
                assertTrue(before.matches(dao.fingerprint()))
            }
            "restore" -> {
                check(dao.countsForBackup().empty)
                fun peak() = File("/proc/self/status").useLines { lines -> lines.first { it.startsWith("VmHWM:") } }
                val before = peak()
                val start = android.os.SystemClock.elapsedRealtime()
                val preview = recovery.preview(password, file::inputStream)
                val elapsed = android.os.SystemClock.elapsedRealtime() - start
                InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply {
                    putString("stream", "Synthetic preview ${elapsed}ms, peak RSS before $before and after ${peak()}\n")
                })
                assertEquals(expected, preview.counts)
                assertTrue(dao.countsForBackup().empty)
                recovery.restore(preview)
                assertEquals(expected, dao.countsForBackup())
            }
            "reopen" -> {
                assertTrue(recovery.compare(password, file::inputStream))
                assertEquals(expected, dao.countsForBackup())
                assertEquals(native, dao.entry(native.id))
                assertEquals(pending, dao.pendingEdit(native.id))
                assertEquals(draft, dao.draft(draft.id))
                assertEquals(0, dao.importDaily(records))
                assertEquals("local change", dao.entry(id(1))!!.body)
                assertEquals(2L, dao.entry(id(1))!!.revision)
                assertEquals(sample.moods, dao.moods(id(2)))
                assertEquals(2301, dao.counts(sample.day, "2024-03-01").first().single().count)
                assertEquals(1150, dao.search(sample.day, sample.day, sample.moods.last(), true).first().size)
                assertEquals(2301, dao.activity().first().distinctBy { it.id }.size)
                assertThrows(RevisionConflict::class.java) { dao.commit(pending.id) }
                dao.writeDraft(dao.read(id(2)).copy(body = "after recovery"))
                dao.commit(checkNotNull(dao.pendingEdit(id(2))).id)
                assertEquals(0, dao.importDaily(records))
                assertEquals("after recovery", dao.entry(id(2))!!.body)
                assertFalse(recovery.compare(password, file::inputStream))
            }
        }
        Unit
    }
}
