package dev.quill.journal.data.local

import androidx.room.*
import dev.quill.journal.transfer.DailyRecord
import java.util.UUID
import kotlinx.coroutines.flow.Flow

class RevisionConflict : Exception()

@Dao
abstract class JournalDao {
    @Transaction
    @Query("""
        SELECT id, day, minute, title, substr(body, 1, 160) AS excerpt
        FROM entry ORDER BY day DESC, minute DESC, createdAt DESC, id DESC
    """)
    abstract fun summaries(): Flow<List<Summary>>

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
    open fun read(id: String): Draft {
        val source = checkNotNull(entry(id))
        return Draft(
            entryId = id, baseRevision = source.revision,
            day = source.day, minute = source.minute, zone = source.zone,
            title = source.title, body = source.body, moods = moods(id),
        )
    }

    @Insert protected abstract fun insertDraft(draft: Draft)
    @Update protected abstract fun updateDraft(draft: Draft)

    @Transaction
    open fun writeDraft(draft: Draft) {
        if (this.draft(draft.id) == null) insertDraft(draft) else updateDraft(draft)
    }

    @Query("DELETE FROM draft WHERE id = :id")
    abstract fun discard(id: String)

    @Insert protected abstract fun insertEntry(entry: Entry)
    @Update protected abstract fun updateEntry(entry: Entry)
    @Insert protected abstract fun insertMoods(moods: List<Mood>)

    @Insert protected abstract fun insertOrigin(origin: DailyOrigin)
    @Query("SELECT count(*) FROM daily_origin") abstract fun importedCount(): Int
    @Query("SELECT count(*) FROM entry") abstract fun entryCount(): Int
    @Query("SELECT count(*) FROM draft") abstract fun draftCount(): Int
    @Query("SELECT * FROM daily_origin WHERE id = :id")
    protected abstract fun origin(id: String): DailyOrigin?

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
        )
        if (old == null) insertEntry(saved) else updateEntry(saved)
        clearMoods(saved.id)
        insertMoods(draft.moods.mapIndexed { index, symbol -> Mood(saved.id, index, symbol) })
        discard(draftId)
        return saved.id
    }
}
