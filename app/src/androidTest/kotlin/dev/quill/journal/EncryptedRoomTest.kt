package dev.quill.journal

import androidx.test.platform.app.InstrumentationRegistry
import dev.quill.journal.data.local.*
import dev.quill.journal.transfer.DailyRecord
import java.security.SecureRandom
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.zetetic.database.DatabaseErrorHandler
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteOpenHelper
import org.json.JSONObject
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
    fun populatedSchemaOneUpgradesThroughTwo() = upgradeFrom(1)

    @Test
    fun populatedSchemaTwoRetainsImportHistory() = upgradeFrom(2)

    private fun upgradeFrom(version: Int) {
        System.loadLibrary("sqlcipher")
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val schema = assets.open("${JournalDatabase::class.java.name}/$version.json").bufferedReader().use {
            JSONObject(it.readText()).getJSONObject("database")
        }
        val legacy = object : SQLiteOpenHelper(
            context, name, key.copyOf(), null, version, 0,
            DatabaseErrorHandler { _, failure -> throw failure }, null, false,
        ) {
            override fun onCreate(db: SQLiteDatabase) {
                val tables = schema.getJSONArray("entities")
                for (i in 0 until tables.length()) {
                    val table = tables.getJSONObject(i)
                    fun create(item: JSONObject) {
                        db.execSQL(item.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName")))
                    }
                    create(table)
                    val indices = table.optJSONArray("indices") ?: continue
                    for (j in 0 until indices.length()) create(indices.getJSONObject(j))
                }
                val setup = schema.getJSONArray("setupQueries")
                for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            }

            override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = error("Unexpected upgrade")
        }
        try {
            val sql = legacy.writableDatabase
            for (id in listOf("a", "b")) {
                sql.execSQL("INSERT INTO entry VALUES ('$id','2024-02-29','00:00',NULL,'Title',' body ',3,4,5)")
            }
            sql.execSQL("INSERT INTO entry_mood VALUES ('a',1,'B'),('a',0,'A')")
            sql.execSQL("INSERT INTO draft VALUES ('d','a',3,'2024-02-29','00:00',NULL,'','pending','[]',6)")
            if (version == 2) sql.execSQL("INSERT INTO daily_origin VALUES ('a','digest',1,'original')")
        } finally {
            legacy.close()
        }
        withJournal { dao ->
            val a = Entry("a", sample.day, sample.minute, null, "Title", " body ", 3, 4, 5)
            assertEquals(listOf(a, a.copy(id = "b")), dao.entriesAfter(""))
            assertEquals(listOf("A", "B"), dao.moods("a"))
            assertEquals(Draft("d", "a", 3, sample.day, sample.minute, null, "", "pending", emptyList(), 6),
                dao.pendingEdit("a"))
            assertEquals(if (version == 2) DailyOrigin("a", "digest", 1, "original") else null, dao.origin("a"))
            assertEquals(1, dao.setFavorite("a", true))
            assertEquals(a.copy(favorite = true), dao.entry("a"))
            assertEquals("a", dao.commit("d"))
        }
        withJournal { dao ->
            assertTrue(dao.readSaved("a").favorite)
            assertFalse(dao.readSaved("b").favorite)
            assertEquals(4L, dao.entry("a")!!.revision)
            assertEquals(2, dao.entryCount())
        }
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
                assertFalse(dao.hasFavorites().first())
                assertEquals(1, dao.setFavorite(id, true))
                assertTrue(dao.hasFavorites().first())
                val hit = dao.search(sample.day, sample.day, sample.moods.last(), true, true).first().single()
                assertTrue(hit.favorite)
                assertEquals(id, hit.id)
                assertTrue(dao.search(sample.day, next.day, "", false, true).first().isEmpty())
                assertEquals(listOf(id), dao.summaries(sample.day, next.day).first().filter { it.favorite }.map { it.id })
                assertEquals(3, dao.activity().first().size)
                assertEquals(0, dao.setFavorite("missing", true))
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
            dao.setFavorite(id, true)
            assertEquals(sample.body, dao.read(id).body)
            assertEquals(changed, dao.pendingEdit(id))
            dao.discard(changed.id)
            assertTrue(dao.readSaved(id).favorite)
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
            assertFalse(dao.readSaved(copyId).favorite)
            assertTrue(dao.readSaved(id).favorite)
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
            dao.setFavorite("external", true)
            dao.commit(edit.id)
            assertEquals(0, dao.importDaily(listOf(first)))
            val changed = first.copy(origin = first.origin.copy(original = "changed"))
            assertThrows(IllegalStateException::class.java) { dao.importDaily(listOf(changed)) }
            assertEquals("user edit", dao.entry("external")!!.body)
            assertTrue(dao.entry("external")!!.favorite)
            assertEquals(first.origin, dao.origin("external"))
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
