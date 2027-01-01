package dev.quill.journal.data.repository

import dev.quill.journal.data.local.*
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class Browse(val month: YearMonth, val day: LocalDate? = null, val explore: Explore? = null)
data class JournalIndex(
    val window: Browse,
    val entries: List<Summary>,
    val drafts: List<DraftSummary>,
    val counts: Map<String, Int> = emptyMap(),
    val nearby: Nearby = Nearby(null, null),
    val symbols: List<String> = emptyList(),
    val stats: Statistics? = null,
)

@Singleton
class JournalRepository @Inject constructor(private val storage: EncryptedStorage) {
    private val writes = Mutex()

    internal suspend fun <T> withJournal(block: (JournalDatabase) -> T): T = writes.withLock {
        withContext(Dispatchers.IO) { block(storage.connectedDatabase()) }
    }

    internal fun reopenForVerification() = storage.reopenForVerification()

    fun observe(window: Browse) = flow {
        val dao = storage.connect()
        when (val explore = window.explore) {
            is Search -> {
                val text = explore.text.trim()
                val results = dao.search(
                    explore.from?.toString() ?: "0000-01-01",
                    explore.through?.toString() ?: "9999-12-31",
                    explore.mood, text.isNotEmpty(),
                ).map { rows -> if (text.isEmpty()) rows else rows.mapNotNull { it.match(text) } }
                emitAll(combine(results, dao.symbols(), dao.drafts()) { rows, symbols, drafts ->
                    JournalIndex(window, rows, drafts, symbols = symbols)
                })
                return@flow
            }
            is Insights -> {
                emitAll(dao.activity().map {
                    JournalIndex(window, emptyList(), emptyList(), stats = statistics(it, explore.year))
                })
                return@flow
            }
            null -> Unit
        }
        val start = window.month.atDay(1).toString()
        val end = window.month.plusMonths(1).atDay(1).toString()
        val day = window.day
        if (day == null) {
            emitAll(combine(dao.summaries(start, end), dao.drafts(), dao.nearby(start, end)) { rows, drafts, next ->
                JournalIndex(window, rows, drafts, nearby = next)
            })
        } else {
            val entries = dao.summaries(day.toString(), day.plusDays(1).toString())
            emitAll(combine(entries, dao.drafts(), dao.counts(start, end)) { rows, drafts, counts ->
                JournalIndex(window, rows, drafts, counts.associate { it.day to it.count })
            })
        }
    }.flowOn(Dispatchers.IO)

    fun requiresAuthentication() = storage.requiresAuthentication

    suspend fun setAuthentication(enabled: Boolean) = withContext(Dispatchers.IO) {
        storage.setAuthentication(enabled)
    }

    suspend fun read(id: String) = withContext(Dispatchers.IO) { storage.journal().read(id) }

    suspend fun resume(id: String) = withContext(Dispatchers.IO) {
        checkNotNull(storage.journal().draft(id))
    }

    suspend fun edit(saved: Draft) = withContext(Dispatchers.IO) {
        storage.journal().pendingEdit(checkNotNull(saved.entryId))
    }

    suspend fun persist(draft: Draft) = writes.withLock {
        withContext(Dispatchers.IO) {
            storage.journal().writeDraft(draft.copy(updatedAt = System.currentTimeMillis()))
        }
    }

    suspend fun discard(id: String) = writes.withLock {
        withContext(Dispatchers.IO) { storage.journal().discard(id) }
    }

    suspend fun save(draft: Draft, asCopy: Boolean) = writes.withLock {
        withContext(Dispatchers.IO) {
            val dao = storage.journal()
            dao.writeDraft(draft.copy(updatedAt = System.currentTimeMillis()))
            dao.commit(draft.id, asCopy)
        }
    }
}
