package dev.quill.journal

import androidx.test.platform.app.InstrumentationRegistry
import dev.quill.journal.data.local.*
import dev.quill.journal.transfer.DailyRecord
import java.security.SecureRandom
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class EncryptedRoomTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "probe-${UUID.randomUUID()}.db"
    private val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
    private val sample = Draft(
        day = "2024-02-29", minute = "00:00", zone = null,
        title = "  synthetic  ", body = "  line\n\n\u00a0two\t\n", moods = listOf("✌🏻", "☀️"),
    )

    private fun withJournal(block: (JournalDao) -> Unit) {
        val db = EncryptedStorage.open(context, name, key.copyOf())
        try {
            block(db.journal())
        } finally {
            db.close()
        }
    }

    @After
    fun cleanup() {
        key.fill(0)
        context.deleteDatabase(name)
    }

    @Test
    fun searchUsesInclusiveDatesAndAnyMoodPositionAcrossSavedEntries() {
        withJournal { dao ->
            dao.writeDraft(sample)
            assertTrue(runBlocking { dao.activity().first() }.isEmpty())
            val id = dao.commit(sample.id)
            val next = sample.copy(id = UUID.randomUUID().toString(), day = "2024-03-01", moods = emptyList())
            dao.writeDraft(next)
            val other = dao.commit(next.id)
            runBlocking {
                assertEquals(listOf(id), dao.search(sample.day, sample.day, null, true).first().map { it.id })
                assertEquals(listOf(other, id), dao.search(sample.day, next.day, null, false).first().map { it.id })
                assertEquals(id, dao.search(sample.day, next.day, sample.moods.last(), true).first().single().id)
                assertEquals(other, dao.search(sample.day, next.day, "", false).first().single().id)
                assertEquals(sample.moods.toSet(), dao.symbols().first().toSet())
                assertEquals(3, dao.activity().first().size)
            }
        }
    }

    @Test
    fun dateQueriesExcludeDraftsAndRefreshWhenAnEntryMoves() {
        withJournal { dao ->
            fun february() = runBlocking { dao.counts("2024-02-01", "2024-03-01").first() }
            dao.writeDraft(sample)
            assertTrue(february().isEmpty())
            val first = dao.commit(sample.id)
            assertEquals(listOf(DayCount("2024-02-29", 1)), february())
            val second = sample.copy(id = UUID.randomUUID().toString())
            dao.writeDraft(second)
            dao.commit(second.id)
            val move = dao.read(first).copy(day = "2024-03-01")
            dao.writeDraft(move)
            assertEquals(2, february().single().count)
            dao.commit(move.id)
            assertEquals(1, february().single().count)
            runBlocking {
                assertEquals(1, dao.counts("2024-03-01", "2024-04-01").first().single().count)
                val row = dao.summaries("2024-03-01", "2024-03-02").first().single()
                assertEquals(first, row.id)
                assertEquals(sample.moods, row.moods)
                assertEquals(Nearby("2024-03-01", null), dao.nearby("2024-04-01", "2024-05-01").first())
            }
        }
    }

    @Test
    fun draftsSurviveReopenAndCommitInTheSameMinute() {
        val second = sample.copy(id = UUID.randomUUID().toString(), title = "", moods = emptyList())
        withJournal {
            it.writeDraft(sample)
            it.writeDraft(second)
        }
        val file = context.getDatabasePath(name)
        val header = ByteArray(16)
        file.inputStream().use { assertEquals(16, it.read(header)) }
        assertFalse(header.decodeToString().startsWith("SQLite format 3"))
        withJournal { dao ->
            assertEquals(sample, dao.draft(sample.id))
            val firstId = dao.commit(sample.id)
            val secondId = dao.commit(second.id)
            assertNotEquals(firstId, secondId)
            assertNull(dao.draft(sample.id))
            assertEquals(sample.moods, dao.moods(firstId))
            assertTrue(dao.moods(secondId).isEmpty())
            assertEquals(sample.title, dao.read(firstId).title)
            assertEquals(sample.body, dao.read(firstId).body)
            assertNull(dao.read(firstId).zone)
            val rows = runBlocking { dao.summaries("2024-02-01", "2024-03-01").first() }
            assertEquals(2, rows.size)
            assertEquals(sample.moods, rows.single { it.id == firstId }.moods)
            assertTrue(runBlocking { dao.drafts().first() }.isEmpty())
        }
    }

    @Test
    fun editDiscardCommitAndRevisionConflict() {
        withJournal { dao ->
            dao.writeDraft(sample)
            val id = dao.commit(sample.id)
            val original = dao.read(id)
            val changed = original.copy(body = "replacement", moods = original.moods.reversed())
            dao.writeDraft(changed)
            assertEquals(sample.body, dao.read(id).body)
            assertEquals(changed, dao.pendingEdit(id))
            dao.discard(changed.id)
            assertEquals(sample.body, dao.read(id).body)
            dao.writeDraft(changed)
            assertEquals(id, dao.commit(changed.id))
            assertEquals(2L, dao.read(id).baseRevision)
            assertEquals(changed.moods, dao.moods(id))

            dao.writeDraft(original)
            assertThrows(RevisionConflict::class.java) { dao.commit(original.id) }
            assertEquals(original, dao.draft(original.id))
            assertEquals(changed.body, dao.read(id).body)
            val copyId = dao.commit(original.id, asCopy = true)
            assertNotEquals(id, copyId)
            assertEquals(original.body, dao.read(copyId).body)
            assertEquals(changed.body, dao.read(id).body)
        }
    }

    @Test
    fun failedMoodInsertRollsBackEntryAndRetainsDraft() {
        val db = EncryptedStorage.open(context, name, key.copyOf())
        try {
            val dao = db.journal()
            dao.writeDraft(sample)
            val id = dao.commit(sample.id)
            val edit = dao.read(id).copy(body = "modified", moods = listOf("😌"))
            dao.writeDraft(edit)
            db.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER fail_write BEFORE INSERT ON entry_mood BEGIN SELECT RAISE(ABORT, 'test'); END"
            )
            assertThrows(Exception::class.java) { dao.commit(edit.id) }
            assertEquals(sample.body, dao.read(id).body)
            assertEquals(sample.moods, dao.read(id).moods)
            assertEquals(edit, dao.draft(edit.id))
        } finally {
            db.close()
        }
    }

    @Test
    fun dailyImportPreservesDraftsAndEditsAndRejectsConflicts() {
        withJournal { dao ->
            dao.writeDraft(sample)
            val nativeId = dao.commit(sample.id)
            dao.writeDraft(dao.read(nativeId).copy(body = "pending"))
            fun record(id: String, n: Int): DailyRecord {
                val row = dao.entry(nativeId)!!.copy(id = id)
                return DailyRecord(row, sample.moods, DailyOrigin(id, "synthetic", n, "record $n"))
            }
            val first = record("external", 1)
            val collision = record(nativeId, 2)
            assertThrows(Exception::class.java) { dao.importDaily(listOf(first, collision)) }
            assertNull(dao.entry("external"))
            assertEquals(0, dao.importedCount())
            assertEquals(1, dao.importDaily(listOf(first)))
            val edit = dao.read("external").copy(body = "user edit")
            dao.writeDraft(edit)
            dao.commit(edit.id)
            assertEquals(0, dao.importDaily(listOf(first)))
            val changed = first.copy(origin = first.origin.copy(original = "changed"))
            assertThrows(IllegalStateException::class.java) { dao.importDaily(listOf(changed)) }
            assertEquals("user edit", dao.entry("external")!!.body)
            assertEquals("pending", dao.pendingEdit(nativeId)!!.body)
            assertEquals(2, dao.entryCount())
        }
    }

    @Test
    fun wrongKeyLeavesOriginalReadable() {
        withJournal { it.writeDraft(sample) }
        assertThrows(Exception::class.java) {
            EncryptedStorage.open(context, name, ByteArray(32) { 1 }).close()
        }
        assertTrue(context.getDatabasePath(name).exists())
        withJournal { assertEquals(sample, it.draft(sample.id)) }
    }
}
