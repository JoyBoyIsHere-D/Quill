package dev.quill.journal.transfer

import android.util.JsonWriter
import dev.quill.journal.data.local.JournalDao
import dev.quill.journal.data.repository.JournalRepository
import java.io.*
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.concurrent.Callable
import javax.inject.Inject
import kotlinx.coroutines.*

enum class ExportFormat { TXT, JSON }

class DailyReview internal constructor(
    internal val records: List<DailyRecord>,
    val repeats: Int,
    val conflicts: Int,
    val previous: Int,
    val firstConflict: Int?,
) {
    val total get() = records.size
    val exact get() = repeats == total && previous == total
    val canImport get() = previous == 0 && conflicts == 0
}

internal fun JournalDao.review(records: List<DailyRecord>): DailyReview {
    var repeats = 0
    var conflicts = 0
    var first: Int? = null
    records.forEachIndexed { i, record ->
        val original = origin(record.entry.id)
        if (original == record.origin) {
            repeats++
        } else if (original != null || entry(record.entry.id) != null) {
            conflicts++
            if (first == null) first = i + 1
        }
    }
    return DailyReview(records, repeats, conflicts, importedCount(), first)
}

internal fun JournalDao.exportSaved(format: ExportFormat, writer: Writer, checkpoint: () -> Unit) {
    val json = if (format == ExportFormat.JSON) JsonWriter(writer).beginArray() else null
    if (json == null) writer.write("Quill\n\n")
    val count = entryCount()
    var offset = 0
    while (offset < count) {
        checkpoint()
        val page = exportPage(offset)
        check(page.isNotEmpty())
        for (e in page) {
            val symbols = moods(e.id)
            if (json == null) {
                writer.write("${e.day} ${e.minute}${e.zone?.let { " ($it)" }.orEmpty()}\n")
                if (symbols.isNotEmpty()) writer.write(symbols.joinToString(" ") + "\n")
                if (e.title.isNotEmpty()) writer.write(e.title + "\n")
                writer.write(e.body)
                writer.write("\n\n")
            } else {
                json.beginObject()
                    .name("id").value(e.id).name("day").value(e.day).name("minute").value(e.minute)
                    .name("zone").value(e.zone).name("title").value(e.title).name("body").value(e.body)
                    .name("revision").value(e.revision).name("createdAt").value(e.createdAt)
                    .name("updatedAt").value(e.updatedAt).name("favorite").value(e.favorite)
                    .name("moods").beginArray()
                for (symbol in symbols) json.value(symbol)
                json.endArray().endObject()
            }
        }
        offset += page.size
    }
    check(offset == count)
    json?.endArray()
    writer.flush()
}

class Portability @Inject constructor(private val repository: JournalRepository) {
    suspend fun inspect(source: () -> InputStream): DailyReview = withContext(Dispatchers.IO) {
        val records = source().use { readDailyFile(it) }
        repository.withJournal { db -> db.runInTransaction(Callable { db.journal().review(records) }) }
    }

    suspend fun accept(review: DailyReview) = withContext(NonCancellable + Dispatchers.IO) {
        check(review.canImport)
        repository.withJournal { db ->
            db.runInTransaction {
                val dao = db.journal()
                check(dao.review(review.records).canImport)
                check(dao.importDaily(review.records) == review.total)
            }
        }
    }

    suspend fun export(format: ExportFormat, destination: () -> OutputStream, reopen: () -> InputStream) =
        withContext(Dispatchers.IO) {
            val hash = MessageDigest.getInstance("SHA-256")
            reopen().use { check(it.read() == -1) }
            destination().use { stream ->
                val writer = DigestOutputStream(stream, hash).bufferedWriter()
                repository.withJournal { db ->
                    db.runInTransaction { db.journal().exportSaved(format, writer) { ensureActive() } }
                }
            }
            val expected = hash.digest()
            reopen().use { stream ->
                val input = DigestInputStream(stream, hash)
                val buffer = ByteArray(65536)
                while (input.read(buffer) >= 0) ensureActive()
            }
            check(expected.contentEquals(hash.digest()))
        }
}
