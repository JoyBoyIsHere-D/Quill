package dev.quill.journal.backup

import dev.quill.journal.data.local.*
import java.io.*
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

data class BackupCounts(val entries: Int, val moods: Int, val drafts: Int, val origins: Int) {
    val empty get() = entries == 0 && moods == 0 && drafts == 0 && origins == 0

    init {
        require(entries in 0..100_000 && drafts in 0..100_000)
        require(moods in 0..minOf(entries * 64, 1_000_000) && origins in 0..minOf(entries, 10_000))
    }
}

internal fun JournalDao.countsForBackup() = BackupCounts(entryCount(), moodCount(), draftCount(), importedCount())

internal class Snapshot(val counts: BackupCounts, private val hash: ByteArray) {
    fun matches(other: Snapshot) = counts == other.counts && hash.contentEquals(other.hash)
}

private const val MAX_TEXT = 1 shl 20
private fun DataOutputStream.text(value: String) {
    require(value.length <= MAX_TEXT)
    val bytes = value.encodeToByteArray(throwOnInvalidSequence = true)
    require(bytes.size <= MAX_TEXT)
    writeInt(bytes.size)
    write(bytes)
}

private fun DataOutputStream.optional(value: String?) {
    if (value == null) writeInt(-1) else text(value)
}

private fun <T> pages(next: (T?) -> List<T>) = sequence {
    var last: T? = null
    while (true) {
        val page = next(last)
        if (page.isEmpty()) break
        yieldAll(page)
        last = page.last()
    }
}

// The latest wire format is also the canonical representation for comparison.
internal fun JournalDao.snapshot(output: OutputStream): Snapshot {
    val counts = countsForBackup()
    val hash = MessageDigest.getInstance("SHA-256")
    with(DataOutputStream(DigestOutputStream(output, hash).buffered())) {
        writeInt(counts.entries)
        writeInt(counts.moods)
        writeInt(counts.drafts)
        writeInt(counts.origins)
        for (e in pages<Entry> { entriesAfter(it?.id.orEmpty()) }) {
            text(e.id)
            text(e.day)
            text(e.minute)
            optional(e.zone)
            text(e.title)
            text(e.body)
            writeLong(e.revision)
            writeLong(e.createdAt)
            writeLong(e.updatedAt)
            writeBoolean(e.favorite)
        }
        for (m in pages<Mood> { moodsAfter(it?.entryId.orEmpty(), it?.position ?: -1) }) {
            text(m.entryId)
            writeInt(m.position)
            text(m.symbol)
        }
        for (d in pages<Draft> { draftsAfter(it?.id.orEmpty()) }) {
            text(d.id)
            optional(d.entryId)
            writeLong(d.baseRevision ?: 0)
            text(d.day)
            text(d.minute)
            optional(d.zone)
            text(d.title)
            text(d.body)
            writeInt(d.moods.size)
            d.moods.forEach { text(it) }
            writeLong(d.updatedAt)
        }
        for (o in pages<DailyOrigin> { originsAfter(it?.id.orEmpty()) }) {
            text(o.id)
            text(o.fileDigest)
            writeInt(o.ordinal)
            text(o.original)
        }
        flush()
    }
    return Snapshot(counts, hash.digest())
}

internal fun JournalDao.fingerprint() = snapshot(object : OutputStream() {
    override fun write(b: Int) = Unit
    override fun write(b: ByteArray, off: Int, len: Int) = Unit
})

private fun DataInputStream.text(max: Int = MAX_TEXT, size: Int = readInt()): String {
    require(size in 0..max)
    return ByteArray(size).also { readFully(it) }.decodeToString(throwOnInvalidSequence = true)
}

private fun DataInputStream.optional(max: Int) = when (val size = readInt()) {
    -1 -> null
    else -> text(max, size)
}

private fun DataInputStream.nextId(previous: String) = text(36).also {
    require(it > previous && it.length == 36 && UUID.fromString(it).toString() == it)
}

private fun DataInputStream.day() = text(10).also {
    require(it.length == 10 && LocalDate.parse(it).toString() == it)
}

private fun DataInputStream.minute() = text(5).also {
    require(it.length == 5 && LocalTime.parse(it).toString() == it)
}

private fun DataInputStream.symbol() = text(256).also { require(it.isNotBlank()) }

// The first pass has no target. The second runs entirely inside the activation transaction.
internal fun readPayload(input: InputStream, version: Int, target: JournalDao? = null): Snapshot {
    if (version !in 1..ARCHIVE_VERSION) throw UnsupportedArchive()
    val hash = MessageDigest.getInstance("SHA-256")
    // Buffer below the digest so read-ahead cannot hash fields beyond a missing v1 flag.
    with(DataInputStream(DigestInputStream(input.buffered(), hash))) {
        val counts = BackupCounts(readInt(), readInt(), readInt(), readInt())
        val revisions = mutableMapOf<String, Long>()
        var previous = ""
        repeat(counts.entries) {
            val id = nextId(previous)
            previous = id
            val e = Entry(
                id, day(), minute(), optional(256), text(), text(), readLong(), readLong(), readLong(),
                favorite = if (version == 1) {
                    hash.update(0.toByte())
                    false
                } else {
                    readUnsignedByte().also { require(it in 0..1) } == 1
                },
            )
            require(e.revision in 1 until Long.MAX_VALUE)
            revisions[id] = e.revision
            target?.insertEntry(e)
        }
        previous = ""
        var position = 0
        repeat(counts.moods) {
            val id = text(36)
            if (id != previous) {
                require(id > previous && id in revisions)
                previous = id
                position = 0
            }
            require(position < 64 && readInt() == position)
            val mood = Mood(id, position++, symbol())
            target?.insertMoods(listOf(mood))
        }
        previous = ""
        val edits = mutableSetOf<String>()
        repeat(counts.drafts) {
            val id = nextId(previous)
            previous = id
            val parent = optional(36)
            val base = readLong()
            if (parent == null) require(base == 0L)
            else require(edits.add(parent) && base in 1..requireNotNull(revisions[parent]))
            val draft = Draft(
                id, parent, base.takeIf { parent != null }, day(), minute(), optional(256), text(), text(),
                List(readInt().also { require(it in 0..64) }) { symbol() }, readLong(),
            )
            target?.insertDraft(draft)
        }
        previous = ""
        var digest: String? = null
        val ordinals = mutableSetOf<Int>()
        val hex = Regex("[0-9a-f]{64}")
        repeat(counts.origins) {
            val id = nextId(previous)
            previous = id
            val origin = DailyOrigin(id, text(64), readInt(), text())
            require(id in revisions && hex.matches(origin.fileDigest))
            require(digest == null || digest == origin.fileDigest)
            digest = origin.fileDigest
            require(origin.ordinal in 1..counts.origins && ordinals.add(origin.ordinal))
            require(origin.original.isNotEmpty())
            target?.insertOrigin(origin)
        }
        require(read() == -1)
        return Snapshot(counts, hash.digest())
    }
}
