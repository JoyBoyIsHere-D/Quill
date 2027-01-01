package dev.quill.journal.backup

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.quill.journal.data.local.JournalDatabase
import dev.quill.journal.data.repository.JournalRepository
import java.io.*
import java.util.concurrent.Callable
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*

class JournalOccupied : Exception()
class VerificationPending : Exception()

class Preview internal constructor(
    internal val file: File,
    internal val archive: Archive,
    internal val snapshot: Snapshot,
) : Closeable {
    val counts get() = snapshot.counts
    override fun close() {
        file.delete()
    }
}

internal fun JournalDatabase.restore(preview: Preview) = runInTransaction {
    val dao = journal()
    if (!dao.countsForBackup().empty) throw JournalOccupied()
    val restored = preview.archive.read(preview.file, dao)
    check(preview.snapshot.matches(restored) && restored.matches(dao.fingerprint()))
}

@Singleton
class Recovery @Inject constructor(
    @ApplicationContext context: Context,
    private val repository: JournalRepository,
) {
    private val scratch by lazy {
        File(context.cacheDir, "recovery").apply {
            mkdirs()
            // Abandoned ciphertext from a prior process. This directory is private to Recovery.
            listFiles()?.filter { it.name.startsWith("stage-") }?.forEach { it.delete() }
        }
    }

    private fun temporary() = File.createTempFile("stage-", ".quill", scratch)

    suspend fun backup(
        password: ByteArray,
        destination: () -> OutputStream,
        reopen: () -> InputStream,
    ): BackupCounts = withContext(Dispatchers.IO) {
        val file = temporary()
        try {
            val archive = Archive.create(password)
            val expected = repository.withJournal { db ->
                db.runInTransaction(Callable { archive.write(file, db.journal()) })
            }
            check(expected.matches(archive.read(file)))
            ensureActive()
            destination().use { output ->
                file.inputStream().use { it.copyArchive(output) { ensureActive() } }
            }
            // Read back through the provider. Validate the passphrase, all fields and final tag.
            reopen().use { input ->
                file.outputStream().use { input.copyArchive(it) { ensureActive() } }
            }
            check(expected.matches(Archive.open(file, password).read(file)))
            expected.counts
        } finally {
            file.delete()
        }
    }

    suspend fun preview(password: ByteArray, source: () -> InputStream): Preview {
        var file: File? = null
        try {
            return withContext(Dispatchers.IO) {
                repository.withJournal { db ->
                    if (!db.journal().countsForBackup().empty) throw JournalOccupied()
                }
                val local = temporary().also { file = it }
                source().use { input ->
                    local.outputStream().use { input.copyArchive(it) { ensureActive() } }
                }
                val archive = Archive.open(local, password)
                Preview(local, archive, archive.read(local))
            }
        } catch (e: Exception) {
            file?.delete()
            throw e
        }
    }

    suspend fun compare(password: ByteArray, source: () -> InputStream): Boolean = withContext(Dispatchers.IO) {
        val file = temporary()
        try {
            source().use { input ->
                file.outputStream().use { input.copyArchive(it) { ensureActive() } }
            }
            val expected = Archive.open(file, password).read(file)
            repository.withJournal { verify(expected) }
        } finally {
            file.delete()
        }
    }

    private fun verify(expected: Snapshot): Boolean {
        val reopened = repository.reopenForVerification()
        return try {
            reopened.runInTransaction(Callable { expected.matches(reopened.journal().fingerprint()) })
        } finally {
            reopened.close()
        }
    }

    // No cancellation window between activation and read-back. Never replay after commit.
    suspend fun restore(preview: Preview) = withContext(NonCancellable + Dispatchers.IO) {
        preview.use {
            repository.withJournal { db ->
                db.restore(it)
                try {
                    check(verify(it.snapshot))
                } catch (_: Exception) {
                    throw VerificationPending()
                }
            }
        }
    }
}
