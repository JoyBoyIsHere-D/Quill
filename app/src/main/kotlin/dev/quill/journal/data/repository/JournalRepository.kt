package dev.quill.journal.data.repository

import dev.quill.journal.data.local.*
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class JournalIndex(val entries: List<Summary>, val drafts: List<DraftSummary>)

@Singleton
class JournalRepository @Inject constructor(private val storage: EncryptedStorage) {
    private val writes = Mutex()

    fun observe() = flow {
        val dao = storage.connect()
        emitAll(combine(dao.summaries(), dao.drafts(), ::JournalIndex))
    }.flowOn(Dispatchers.IO)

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
