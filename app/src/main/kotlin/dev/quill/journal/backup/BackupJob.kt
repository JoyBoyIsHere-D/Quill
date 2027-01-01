package dev.quill.journal.backup

import android.Manifest
import android.app.*
import android.app.job.*
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.net.toUri
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.quill.journal.MainActivity
import dev.quill.journal.R
import dev.quill.journal.data.preferences.BackupPreferences
import dev.quill.journal.data.preferences.Schedule
import java.security.KeyStore
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val JOB = 604
private const val CHANNEL = "backup_reminders"
private const val ALIAS = "quill.scheduled.v1"
private const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

// Android can dispatch a newly registered periodic job immediately, including on reconfiguration.
internal fun Schedule.automaticDue(now: Long): Boolean {
    if (folder == null) return false
    val last = lastAutomatic ?: return true
    return now < last || now - last >= TimeUnit.DAYS.toMillis(days.toLong()) - TimeUnit.HOURS.toMillis(1)
}

// Dedicated device key. The journal and its authentication choices are independent.
internal object ScheduledSecret {
    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        check(create)
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    fun wrap(folder: String, bytes: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        cipher.updateAAD(folder.toByteArray())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(bytes), Base64.NO_WRAP)
    }

    fun unwrap(folder: String, wrapped: String): ByteArray {
        val bytes = Base64.decode(wrapped, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(folder.toByteArray())
        return cipher.doFinal(bytes, 12, bytes.size - 12)
    }
}

@Singleton
class BackupSchedule @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val preferences: BackupPreferences,
    private val recovery: Recovery,
) {
    private val mutex = Mutex()
    private val resolver = context.contentResolver
    private val jobs = context.getSystemService(JobScheduler::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)

    private fun register(value: Schedule) {
        if (value.folder == null && !value.reminders) {
            jobs.cancel(JOB)
            return
        }
        require(value.days == 1 || value.days == 7)
        val info = JobInfo.Builder(JOB, ComponentName(context, BackupJob::class.java))
            .setPeriodic(TimeUnit.DAYS.toMillis(value.days.toLong()), TimeUnit.HOURS.toMillis(1))
            .setPersisted(true).build()
        check(jobs.schedule(info) == JobScheduler.RESULT_SUCCESS)
    }

    private suspend fun apply(old: Schedule, next: Schedule) {
        register(next)
        try {
            preferences.update(next)
        } catch (e: Exception) {
            register(old)
            throw e
        }
        if (!next.reminders) notifications.cancel(JOB)
        if (old.folder != null && old.folder != next.folder) {
            runCatching { resolver.releasePersistableUriPermission(old.folder.toUri(), ACCESS) }
        }
    }

    suspend fun configure(change: (Schedule) -> Schedule) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val old = preferences.schedule.first()
            apply(old, change(old))
        }
    }

    suspend fun enable(tree: Uri, password: ByteArray) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val old = preferences.schedule.first()
            val folder = tree.toString()
            resolver.takePersistableUriPermission(tree, ACCESS)
            try {
                val wrapped = ScheduledSecret.wrap(folder, password)
                val next = old.copy(folder = folder, secret = wrapped, failed = false)
                write(next)
                withContext(NonCancellable) { apply(old, next.copy(lastAutomatic = System.currentTimeMillis())) }
            } catch (e: Exception) {
                if (old.folder != folder) runCatching { resolver.releasePersistableUriPermission(tree, ACCESS) }
                throw e
            }
        }
    }

    private suspend fun write(settings: Schedule) {
        val folder = checkNotNull(settings.folder)
        val password = ScheduledSecret.unwrap(folder, checkNotNull(settings.secret))
        try {
            val tree = folder.toUri()
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            lateinit var file: Uri
            recovery.backup(password, {
                file = checkNotNull(DocumentsContract.createDocument(resolver, parent, "application/octet-stream",
                    "Quill-${LocalDate.now()}-${UUID.randomUUID()}.quill"))
                checkNotNull(resolver.openInputStream(file)).use { check(it.read() == -1) }
                checkNotNull(resolver.openOutputStream(file, "w"))
            }, { checkNotNull(resolver.openInputStream(file)) })
            preferences.recordVerified()
        } finally {
            password.fill(0)
        }
    }

    suspend fun runScheduled() = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = preferences.schedule.first()
            var failed = false
            if (current.automaticDue(System.currentTimeMillis())) {
                try {
                    write(current)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    failed = true
                }
                preferences.update(current.copy(failed = failed,
                    lastAutomatic = if (failed) current.lastAutomatic else System.currentTimeMillis()))
            }
            val last = preferences.lastVerified.first()
            val due = last == null || System.currentTimeMillis() - last >= TimeUnit.DAYS.toMillis(current.days.toLong())
            if (current.reminders && (failed || due)) remind() else notifications.cancel(JOB)
        }
    }

    private fun remind() {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) return
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.reminders),
            NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, JOB, Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        notifications.notify(JOB, Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_nib).setContentTitle(context.getString(R.string.app_name))
            .setContentText(context.getString(R.string.reminder_text)).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true).setContentIntent(open).build())
    }
}

@AndroidEntryPoint
class BackupJob : JobService() {
    @Inject lateinit var schedule: BackupSchedule
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running = CoroutineScope(Dispatchers.Main).launch {
            try {
                schedule.runScheduled()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
            } finally {
                if (isActive) jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return false
    }
}
