package dev.quill.journal.backup

import com.google.crypto.tink.StreamingAead
import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import com.lambdapioneer.argon2kt.Argon2Kt
import com.lambdapioneer.argon2kt.Argon2Mode
import com.lambdapioneer.argon2kt.Argon2Version
import dev.quill.journal.data.local.JournalDao
import java.io.*
import java.security.SecureRandom

private const val MAX_BYTES = 256L * 1024 * 1024
private const val SALT_SIZE = 16
private val magic = "QUILL".encodeToByteArray()
internal const val ARCHIVE_VERSION = 2

class UnsupportedArchive : Exception()
class ArchiveTooLarge : Exception()

internal fun InputStream.copyArchive(output: OutputStream, checkpoint: () -> Unit = {}) {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        checkpoint()
        val n = read(buffer)
        if (n < 0) return
        total += n
        if (total > MAX_BYTES) throw ArchiveTooLarge()
        output.write(buffer, 0, n)
    }
}

// Fixed parameters. No untrusted cost, allocation or algorithm selection from a document.
private fun derive(password: ByteArray, header: ByteArray): StreamingAead {
    require(password.size in 1..4096)
    val result = Argon2Kt().hash(
        Argon2Mode.ARGON2_ID, password, header.takeLast(SALT_SIZE).toByteArray(),
        3, 65_536, 4, 32, Argon2Version.V13,
    )
    val key = result.rawHashAsByteArray()
    try {
        return AesGcmHkdfStreaming(key, "HmacSha256", 32, 1 shl 20, 0)
    } finally {
        key.fill(0)
        for (buffer in listOf(result.rawHash, result.encodedOutput)) {
            buffer.clear()
            while (buffer.hasRemaining()) buffer.put(0)
        }
    }
}

internal class Archive private constructor(
    private val header: ByteArray,
    private val cipher: StreamingAead,
) {
    companion object {
        fun create(password: ByteArray): Archive {
            val salt = ByteArray(SALT_SIZE).also { SecureRandom().nextBytes(it) }
            val header = magic + ARCHIVE_VERSION.toByte() + salt
            return Archive(header, derive(password, header))
        }

        fun open(file: File, password: ByteArray): Archive {
            if (file.length() > MAX_BYTES) throw ArchiveTooLarge()
            val header = ByteArray(magic.size + 1 + SALT_SIZE)
            file.inputStream().use { DataInputStream(it).readFully(header) }
            require(header.copyOf(magic.size).contentEquals(magic))
            if (header[magic.size].toInt() !in 1..ARCHIVE_VERSION) throw UnsupportedArchive()
            return Archive(header, derive(password, header))
        }
    }

    fun write(file: File, dao: JournalDao): Snapshot {
        check(header[magic.size].toInt() == ARCHIVE_VERSION)
        return file.outputStream().use { write(it, dao) }
    }

    private fun write(out: OutputStream, dao: JournalDao): Snapshot {
        out.write(header)
        return cipher.newEncryptingStream(out, header).use { encrypted ->
            dao.snapshot(object : OutputStream() {
                // Reserve room for Tink's header and per-segment authentication tags.
                private var remaining = MAX_BYTES - 8192
                override fun write(b: Int) = write(byteArrayOf(b.toByte()))
                override fun write(b: ByteArray, off: Int, len: Int) {
                    remaining -= len
                    if (remaining < 0) throw ArchiveTooLarge()
                    encrypted.write(b, off, len)
                }
            })
        }
    }

    fun read(file: File, target: JournalDao? = null): Snapshot = file.inputStream().use { input ->
        val actual = ByteArray(header.size)
        DataInputStream(input).readFully(actual)
        require(actual.contentEquals(header))
        cipher.newDecryptingStream(input, header).use { readPayload(it, header[magic.size].toInt(), target) }
    }
}
