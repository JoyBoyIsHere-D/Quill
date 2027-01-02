package dev.quill.journal.data.local

import androidx.room.*
import dev.quill.journal.transfer.DailyRecord
import java.util.UUID
import kotlinx.coroutines.flow.Flow

class RevisionConflict : Exception()

data class DayCount(val day: String, val count: Int)
data class ActivityRow(val id: String, val day: String, val symbol: String?)
data class Nearby(val earlier: String?, val later: String?)

@Dao
abstract class JournalDao {
    @Transaction
    @Query("""
        SELECT id, day, minute, title, favorite,
               CASE WHEN :fullText THEN body ELSE substr(body, 1, 160) END AS excerpt
        FROM entry WHERE day BETWEEN :start AND :end AND (:favoritesOnly = 0 OR favorite = 1) AND (
            :mood IS NULL OR
            (:mood = '' AND NOT EXISTS (SELECT 1 FROM entry_mood WHERE entryId = entry.id)) OR
            EXISTS (SELECT 1 FROM entry_mood WHERE entryId = entry.id AND symbol = :mood)
        )
        ORDER BY day DESC, minute DESC, createdAt DESC, id DESC
    """)
    abstract fun search(
        start: String, end: String, mood: String?, fullText: Boolean, favoritesOnly: Boolean = false,
    ): Flow<List<Summary>>

    @Query("SELECT EXISTS(SELECT 1 FROM entry WHERE favorite = 1)")
    abstract fun hasFavorites(): Flow<Boolean>

    @Query("SELECT DISTINCT symbol FROM entry_mood ORDER BY symbol")
    abstract fun symbols(): Flow<List<String>>

    @Query("""
        SELECT DISTINCT entry.id, entry.day, entry_mood.symbol
        FROM entry LEFT JOIN entry_mood ON entry.id = entry_mood.entryId
    """)
    abstract fun activity(): Flow<List<ActivityRow>>

    @Transaction
    @Query("""
        SELECT id, day, minute, title, favorite, substr(body, 1, 160) AS excerpt
        FROM entry WHERE day >= :start AND day < :end
        ORDER BY day DESC, minute DESC, createdAt DESC, id DESC
    """)
    abstract fun summaries(start: String, end: String): Flow<List<Summary>>

    @Query("SELECT day, COUNT(*) AS count FROM entry WHERE day >= :start AND day < :end GROUP BY day")
    abstract fun counts(start: String, end: String): Flow<List<DayCount>>

    @Query("""
        SELECT (SELECT MAX(day) FROM entry WHERE day < :start) AS earlier,
               (SELECT MIN(day) FROM entry WHERE day >= :end) AS later
    """)
    abstract fun nearby(start: String, end: String): Flow<Nearby>

    @Query("""
        SELECT id, entryId, day, minute, title, substr(body, 1, 100) AS excerpt
        FROM draft ORDER BY updatedAt DESC, id
    """)
    abstract fun drafts(): Flow<List<DraftSummary>>

    @Query("SELECT * FROM draft WHERE id = :id")
    abstract fun draft(id: String): Draft?

    @Query("SELECT * FROM draft WHERE entryId = :entryId")
    abstract fun pendingEdit(entryId: String): Draft?

    @Query("SELECT * FROM entry WHERE id = :id")
    abstract fun entry(id: String): Entry?

    @Query("SELECT symbol FROM entry_mood WHERE entryId = :id ORDER BY position")
    abstract fun moods(id: String): List<String>

    @Transaction
    open fun readSaved(id: String): SavedEntry {
        val source = checkNotNull(entry(id))
        val content = Draft(
            entryId = id, baseRevision = source.revision,
            day = source.day, minute = source.minute, zone = source.zone,
            title = source.title, body = source.body, moods = moods(id),
        )
        return SavedEntry(content, source.favorite)
    }

    fun read(id: String): Draft = readSaved(id).content

    @Query("UPDATE entry SET favorite = :value WHERE id = :id")
    abstract fun setFavorite(id: String, value: Boolean): Int

    @Insert abstract fun insertDraft(draft: Draft)
    @Update protected abstract fun updateDraft(draft: Draft)

    @Transaction
    open fun writeDraft(draft: Draft) {
        if (this.draft(draft.id) == null) insertDraft(draft) else updateDraft(draft)
    }

    @Query("DELETE FROM draft WHERE id = :id")
    abstract fun discard(id: String)

    @Insert abstract fun insertEntry(entry: Entry)
    @Update protected abstract fun updateEntry(entry: Entry)
    @Insert abstract fun insertMoods(moods: List<Mood>)

    @Insert abstract fun insertOrigin(origin: DailyOrigin)
    @Query("SELECT count(*) FROM entry_mood") abstract fun moodCount(): Int

    // Full records in canonical order. Page within one transaction, including empty sections.
    @Query("SELECT * FROM entry WHERE id > :after ORDER BY id LIMIT 16")
    abstract fun entriesAfter(after: String): List<Entry>
    @Query("SELECT * FROM entry_mood WHERE entryId > :after OR (entryId = :after AND position > :position) ORDER BY entryId, position LIMIT 256")
    abstract fun moodsAfter(after: String, position: Int): List<Mood>
    @Query("SELECT * FROM draft WHERE id > :after ORDER BY id LIMIT 16")
    abstract fun draftsAfter(after: String): List<Draft>
    @Query("SELECT * FROM daily_origin WHERE id > :after ORDER BY id LIMIT 16")
    abstract fun originsAfter(after: String): List<DailyOrigin>
    @Query("SELECT count(*) FROM daily_origin") abstract fun importedCount(): Int
    @Query("SELECT count(*) FROM entry") abstract fun entryCount(): Int
    @Query("SELECT count(*) FROM draft") abstract fun draftCount(): Int
    @Query("SELECT * FROM daily_origin WHERE id = :id")
    abstract fun origin(id: String): DailyOrigin?

    @Query("SELECT * FROM entry ORDER BY day, minute, id LIMIT 32 OFFSET :offset")
    abstract fun exportPage(offset: Int): List<Entry>

    // One verified source file per diary. A changed export requires reconciliation.
    @Transaction
    open fun importDaily(records: List<DailyRecord>): Int {
        val existing = importedCount()
        check(existing == 0 || existing == records.size)
        val before = entryCount()
        val drafts = draftCount()
        for ((index, record) in records.withIndex()) {
            val row = record.entry
            if (existing > 0) {
                check(origin(row.id) == record.origin) { "Conflict at record ${index + 1}" }
                continue
            }
            insertEntry(row)
            insertMoods(record.symbols.mapIndexed { i, symbol -> Mood(row.id, i, symbol) })
            insertOrigin(record.origin)
            check(entry(row.id) == row && moods(row.id) == record.symbols) {
                "Verification failed at record ${index + 1}"
            }
        }
        val added = records.size - existing
        check(importedCount() == records.size && entryCount() == before + added && draftCount() == drafts)
        return added
    }

    @Query("DELETE FROM entry_mood WHERE entryId = :id")
    protected abstract fun clearMoods(id: String)

    // A draft is persisted before this transaction. Any failure leaves it recoverable.
    @Transaction
    open fun commit(draftId: String, asCopy: Boolean = false): String {
        val draft = checkNotNull(draft(draftId))
        require(draft.hasContent)
        val old = if (asCopy) null else draft.entryId?.let { entry(it) }
        if (!asCopy && (old?.revision != draft.baseRevision || old?.id != draft.entryId)) {
            throw RevisionConflict()
        }
        val now = System.currentTimeMillis()
        val saved = Entry(
            old?.id ?: UUID.randomUUID().toString(), draft.day, draft.minute, draft.zone,
            draft.title, draft.body, (old?.revision ?: 0) + 1, old?.createdAt ?: now, now,
            favorite = old?.favorite ?: false,
        )
        if (old == null) insertEntry(saved) else updateEntry(saved)
        clearMoods(saved.id)
        insertMoods(draft.moods.mapIndexed { index, symbol -> Mood(saved.id, index, symbol) })
        discard(draftId)
        return saved.id
    }
}
