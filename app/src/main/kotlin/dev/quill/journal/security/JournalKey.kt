package dev.quill.journal.security

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import dev.quill.journal.BuildConfig
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Only the authenticated, wrapped database key goes on disk. Call on an IO thread. */
class JournalKey(private val context: Context, private val name: String) {
    private val alias = "quill.$name.v1"
    private val file = AtomicFile(File(context.noBackupFilesDir, "$alias.key"))

    fun load(): ByteArray {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(alias, null) as SecretKey?
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        if (file.baseFile.exists()) {
            val bytes = file.readFully()
            check(bytes.size == 12 + 32 + 16)
            cipher.init(Cipher.DECRYPT_MODE, checkNotNull(existing), GCMParameterSpec(128, bytes, 0, 12))
            return cipher.doFinal(bytes, 12, bytes.size - 12)
        }

        // Losing either half of an existing key must never result in a new journal.
        check(!context.getDatabasePath(name).exists())
        cipher.init(Cipher.ENCRYPT_MODE, existing ?: generate())
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        try {
            val wrapped = cipher.iv + cipher.doFinal(key)
            val stream = file.startWrite()
            try {
                stream.write(wrapped)
                file.finishWrite(stream)
            } catch (failure: Exception) {
                file.failWrite(stream)
                throw failure
            }
            check(file.readFully().contentEquals(wrapped))
            return key
        } catch (failure: Exception) {
            key.fill(0)
            throw failure
        }
    }

    @Suppress("DEPRECATION")
    private fun generate(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)

        // A credential-free debug emulator can exercise storage with synthetic data.
        val secure = context.getSystemService(KeyguardManager::class.java).isDeviceSecure
        check(secure || BuildConfig.DEBUG)
        if (secure) {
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
