package dev.quill.journal.transfer

import android.content.Context
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import dev.quill.journal.BuildConfig
import dev.quill.journal.data.local.JournalDao
import java.io.File

// Debug provisioning via an app-private FIFO created by the authorized USB host.
// No exported component, storage permission or journal content in the status file.
internal fun receiveDailyLife(context: Context, open: () -> JournalDao): JournalDao {
    if (!BuildConfig.DEBUG) return open()
    val folder = context.noBackupFilesDir
    val request = File(folder, "daily.request")
    if (!request.exists()) return open()
    val status = File(folder, "daily.status")
    val pipe = File(folder, "daily.pipe")
    val dao = try {
        open()
    } catch (failure: Exception) {
        status.writeText("unlock")
        throw failure
    }
    try {
        val (size, count, digest) = request.readText().trim().split(" ")
        val data = ByteArray(size.toInt().also { require(it in 1..16_777_216) })
        val fd = Os.open(pipe.path, OsConstants.O_RDWR or OsConstants.O_NONBLOCK or OsConstants.O_NOFOLLOW, 0)
        try {
            check(OsConstants.S_ISFIFO(Os.fstat(fd).st_mode))
            status.writeText("ready")
            val deadline = SystemClock.elapsedRealtime() + 60000
            var offset = 0
            while (offset < data.size) {
                check(SystemClock.elapsedRealtime() < deadline)
                try {
                    val read = Os.read(fd, data, offset, data.size - offset)
                    check(read > 0)
                    offset += read
                } catch (failure: ErrnoException) {
                    if (failure.errno != OsConstants.EAGAIN) throw failure
                    Thread.sleep(4)
                }
            }
        } finally {
            Os.close(fd)
        }
        status.writeText("verifying")
        val records = try {
            parseDailyLife(data, count.toInt(), digest)
        } finally {
            data.fill(0)
        }
        val added = dao.importDaily(records)
        val days = records.map { it.entry.day }.distinct().size
        val moods = records.groupingBy { it.symbols.size }.eachCount()
        status.writeText("done added=$added imported=${dao.importedCount()} days=$days moods=$moods total=${dao.entryCount()} drafts=${dao.draftCount()}")
    } catch (bad: InvalidRecord) {
        status.writeText("invalid record ${bad.number}")
    } catch (_: Exception) {
        status.writeText("failed")
    } finally {
        request.delete()
        pipe.delete()
    }
    return dao
}
