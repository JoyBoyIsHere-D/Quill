package dev.quill.journal.security

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import dev.quill.journal.BuildConfig
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/** Access only on an IO thread. A mode change rewraps the same SQLCipher key. */
class JournalKey(private val context: Context, private val name: String) {
    private val alias = "quill.$name.v1"
    private val file = AtomicFile(File(context.noBackupFilesDir, "$alias.key"))
    private val store by lazy { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }
    private val secure get() = context.getSystemService(KeyguardManager::class.java).isDeviceSecure

    @Volatile var requiresAuthentication = true
        private set

    private fun aliasFor(required: Boolean) = if (required) "$alias.auth" else "$alias.device"

    private fun unwrap(bytes: ByteArray): ByteArray {
        // Legacy records contain only the IV, wrapped key and tag. New records prefix a mode.
        val offset = when (bytes.size) {
            60 -> 0
            61 -> 1
            else -> error("Invalid key record")
        }
        val name = if (offset == 0) alias else {
            check(bytes[0].toInt() in 0..1)
            aliasFor(bytes[0].toInt() == 1)
        }
        val key = checkNotNull(store.getKey(name, null) as SecretKey?)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, offset, 12))
        return cipher.doFinal(bytes, offset + 12, 48)
    }

    @Synchronized
    fun load(): ByteArray {
        if (file.baseFile.exists()) {
            val bytes = file.readFully()
            requiresAuthentication = if (bytes.size == 60) {
                val old = checkNotNull(store.getKey(alias, null) as SecretKey?)
                val factory = SecretKeyFactory.getInstance(old.algorithm, "AndroidKeyStore")
                (factory.getKeySpec(old, KeyInfo::class.java) as KeyInfo).isUserAuthenticationRequired
            } else bytes.first().toInt() == 1
            return unwrap(bytes)
        }
        check(!context.getDatabasePath(name).exists())
        check(secure || BuildConfig.DEBUG)
        val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
        try {
            write(raw, secure && !BuildConfig.TEST_UNLOCK_LEGACY)
            return raw
        } catch (failure: Exception) {
            raw.fill(0)
            throw failure
        }
    }

    @Synchronized
    fun change(required: Boolean, legacyOnly: Boolean = false) {
        val original = file.readFully()
        if (legacyOnly && original.size != 60) return
        if (required) check(secure)
        val raw = unwrap(original)
        try {
            write(raw, required)
        } finally {
            raw.fill(0)
        }
    }

    private fun write(raw: ByteArray, required: Boolean) {
        val target = aliasFor(required)
        val key = store.getKey(target, null) as SecretKey? ?: generate(target, required)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val wrapped = byteArrayOf(if (required) 1 else 0) + cipher.iv + cipher.doFinal(raw)
        val verified = unwrap(wrapped)
        try {
            check(verified.contentEquals(raw))
        } finally {
            verified.fill(0)
        }
        val stream = file.startWrite()
        try {
            stream.write(wrapped)
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
        check(file.readFully().contentEquals(wrapped))
        requiresAuthentication = required
    }

    @Suppress("DEPRECATION")
    private fun generate(target: String, required: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            target, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
        if (required) {
            spec.setUserAuthenticationRequired(true)
            if (Build.VERSION.SDK_INT >= 30) {
                spec.setUserAuthenticationParameters(
                    60, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
                )
            } else {
                spec.setUserAuthenticationValidityDurationSeconds(60)
            }
        }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(spec.build())
            generateKey()
        }
    }
}
