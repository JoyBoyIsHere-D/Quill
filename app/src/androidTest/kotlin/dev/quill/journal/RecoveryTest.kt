package dev.quill.journal

import androidx.test.platform.app.InstrumentationRegistry
import dev.quill.journal.backup.*
import dev.quill.journal.data.local.*
import dev.quill.journal.data.preferences.BackupPreferences
import dev.quill.journal.data.repository.JournalRepository
import dev.quill.journal.transfer.*
import org.json.JSONArray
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
    fun scheduledSecretIsBoundToChosenFolder() {
        val wrapped = ScheduledSecret.wrap("synthetic-folder", password)
        assertArrayEquals(password, ScheduledSecret.unwrap("synthetic-folder", wrapped))
        assertThrows(Exception::class.java) { ScheduledSecret.unwrap("other", wrapped) }
    }

    @Test
    fun convertedFileReviewAndPlaintextPreserveLocalEdits() {
        val source = """[{"id":"055e1936-28c2-57a5-8689-043fdd1cd330","date":"2024-02-29","time":"03:47",
            "title":"Test","body":"original","source":"DailyLife","sourceHeader":"Thu 29 Feb, 2024 3 : 47 AM",
            "moods":null,"moodImage":null,"moodEvidence":"No icon visible","attachments":[]}]"""
        val records = readDailyFile(source.byteInputStream())
        val id = records.single().entry.id
        for (bad in listOf(source + "[]", source.replace("03:47", "03:48"),
            source.replace("\"body\":", "\"body\":\"extra\",\"body\":"))) {
            assertThrows(Exception::class.java) { readDailyFile(bad.byteInputStream()) }
        }
        isolated { db ->
            val dao = db.journal()
            assertTrue(dao.review(records).canImport)
            assertEquals(1, dao.importDaily(records))
            val edit = dao.read(id).copy(body = sample.body, moods = sample.moods)
            dao.writeDraft(edit)
            dao.commit(edit.id)
            dao.writeDraft(sample.copy(body = "draft-only"))
            assertTrue(dao.review(records).exact)
            val changed = dao.review(readDailyFile(source.replace("original", "changed").byteInputStream()))
            assertFalse(changed.canImport)
            assertEquals(1, changed.conflicts)
            fun export(format: ExportFormat) = StringWriter().also { dao.exportSaved(format, it) {} }.toString()
            val plain = export(ExportFormat.TXT)
            assertFalse(JSONArray(export(ExportFormat.JSON)).getJSONObject(0).getBoolean("favorite"))
            dao.setFavorite(id, true)
            val json = JSONArray(export(ExportFormat.JSON))
            assertEquals(1, json.length())
            val row = json.getJSONObject(0)
            assertTrue(row.getBoolean("favorite"))
            assertTrue(row.isNull("zone"))
            assertEquals(sample.body, row.getString("body"))
            assertEquals(2L, row.getLong("revision"))
            assertEquals(sample.moods.last(), row.getJSONArray("moods").getString(1))
            val text = export(ExportFormat.TXT)
            assertEquals(plain, text)
            assertTrue(text.contains(sample.body))
            assertFalse(text.contains("draft-only") || text.contains("original"))
        }
    }

    @Test
    fun fullDestinationRollsBackAndCanRetry() {
        val file = File.createTempFile("space", ".quill", context.cacheDir)
        try {
            isolated { source ->
                val dao = source.journal()
                val large = sample.copy(body = "x".repeat(256 * 1024))
                dao.writeDraft(large)
                val archive = Archive.create(password)
                val preview = Preview(file, archive, archive.write(file, dao))
                isolated { target ->
                    val sql = target.openHelper.writableDatabase
                    fun limit(value: Int) = target.runInTransaction(java.util.concurrent.Callable {
                        sql.query("PRAGMA max_page_count=$value").use { it.moveToFirst(); it.getInt(0) }
                    })
                    limit(1)
                    assertThrows(Exception::class.java) { target.restore(preview) }
                    assertTrue(target.journal().countsForBackup().empty)
                    limit(100000)
                    target.restore(preview)
                    assertTrue(target.journal().draft(large.id) == large)
                }
            }
        } finally {
            file.delete()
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
                val saved = dao.commit(sample.id)
                dao.setFavorite(saved, true)
                val expected = cipher.write(file, dao)
                val bytes = file.readBytes()
                assertEquals(2, bytes[5].toInt())
                dao.setFavorite(saved, false)
                assertFalse(expected.matches(dao.fingerprint()))
                dao.setFavorite(saved, true)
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
                    assertTrue(dest.readSaved(saved).favorite)
                    assertTrue(expected.matches(dest.fingerprint()))
                    assertThrows(JournalOccupied::class.java) { target.restore(preview) }
                }
                assertTrue(expected.matches(dao.fingerprint()))
            }
        } finally {
            file.delete()
        }
    }

    private fun archiveVersion(file: File) = DataInputStream(file.inputStream()).use {
        it.readFully(ByteArray(5))
        it.readUnsignedByte()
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
        assumeTrue(step in listOf("export", "upgrade", "restore", "due", "scheduled", "reopen"))
        val storage = EncryptedStorage(context)
        val dao = storage.connect()
        val recovery = Recovery(context, JournalRepository(storage))
        val directory = context.getExternalFilesDir(null)
        val file = File(directory, "synthetic.quill")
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
                dao.setFavorite(id(1), true)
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
            "upgrade" -> {
                // Run only after installing over a populated 0.4.0 portableRecovery export.
                val destination = File(directory, "favorites.quill")
                check(!destination.exists())
                assertEquals(1, archiveVersion(file))
                assertEquals(expected, dao.countsForBackup())
                assertFalse(dao.hasFavorites().first())
                assertTrue(recovery.compare(password, file::inputStream))
                val legacy = Archive.open(file, password)
                isolated { empty ->
                    val snapshot = legacy.read(file)
                    empty.restore(Preview(file, legacy, snapshot))
                    assertTrue(dao.fingerprint().matches(empty.journal().fingerprint()))
                }
                val before = checkNotNull(dao.entry(id(1)))
                dao.setFavorite(id(1), true)
                assertFalse(recovery.compare(password, file::inputStream))
                assertEquals(0, dao.importDaily(records))
                assertEquals(before.copy(favorite = true), dao.entry(id(1)))
                assertEquals(expected, recovery.backup(password, destination::outputStream, destination::inputStream))
                assertTrue(recovery.compare(password, destination::inputStream))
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
            "due", "scheduled" -> {
                // Optional rehearsal after restore, before reopen. Enable a dedicated test
                // folder in Settings, mark the interval due, then run Android job 604.
                check(dao.origin(id(1)) == records.first().origin && dao.readSaved(id(1)).favorite)
                check(recovery.compare(password, file::inputStream))
                val preferences = BackupPreferences(context)
                val settings = preferences.schedule.first()
                val folder = checkNotNull(settings.folder)
                if (step == "due") {
                    check(settings.lastAutomatic != null)
                    preferences.update(settings.copy(lastAutomatic = null))
                } else {
                    check(!settings.failed && settings.lastAutomatic != null)
                    val copy = File(directory, "scheduled.quill")
                    val secret = ScheduledSecret.unwrap(folder, checkNotNull(settings.secret))
                    try {
                        assertEquals(2, archiveVersion(copy))
                        assertTrue(recovery.compare(secret, copy::inputStream))
                        val archive = Archive.open(copy, secret)
                        isolated { empty ->
                            empty.restore(Preview(copy, archive, archive.read(copy)))
                            assertTrue(empty.journal().readSaved(id(1)).favorite)
                        }
                    } finally {
                        secret.fill(0)
                    }
                }
            }
            "reopen" -> {
                assertTrue(recovery.compare(password, file::inputStream))
                val starred = archiveVersion(file) == 2
                assertEquals(starred, dao.readSaved(id(1)).favorite)
                assertEquals(expected, dao.countsForBackup())
                assertEquals(native, dao.entry(native.id))
                assertEquals(pending, dao.pendingEdit(native.id))
                assertEquals(draft, dao.draft(draft.id))
                assertEquals(0, dao.importDaily(records))
                assertEquals(starred, dao.readSaved(id(1)).favorite)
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
