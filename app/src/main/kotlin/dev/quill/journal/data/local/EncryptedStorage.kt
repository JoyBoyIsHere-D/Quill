package dev.quill.journal.data.local

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteOpenHelper
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.quill.journal.security.JournalKey
import dev.quill.journal.transfer.receiveDailyLife
import javax.inject.Inject
import javax.inject.Singleton
import net.zetetic.database.DatabaseErrorHandler
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteOpenHelper

@Singleton
class EncryptedStorage @Inject constructor(@ApplicationContext private val context: Context) {
    private val database by lazy {
        val name = "journal.db"
        open(context, name, JournalKey(context, name).load())
    }

    fun journal() = database.journal()

    fun connect() = receiveDailyLife(context, ::journal)

    companion object {
        fun open(context: Context, name: String, key: ByteArray): JournalDatabase {
            System.loadLibrary("sqlcipher")
            // SQLCipher can open additional WAL connections throughout the session.
            val sessionKey = key.copyOf()
            key.fill(0)
            val db = Room.databaseBuilder(context, JournalDatabase::class.java, name)
                .openHelperFactory(CipherFactory(sessionKey))
                .build()
            try {
                // Open eagerly so that a failed unlock isn't cached as a working database.
                db.openHelper.writableDatabase
                return db
            } catch (failure: Exception) {
                sessionKey.fill(0)
                db.close()
                throw failure
            }
        }
    }
}

// SQLCipher's default corruption callback deletes files. Always propagate the failure instead.
private class CipherFactory(private val key: ByteArray) : SupportSQLiteOpenHelper.Factory {
    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
        val callback = configuration.callback
        return object : SQLiteOpenHelper(
            configuration.context, configuration.name, key, null, callback.version, 0,
            DatabaseErrorHandler { _, failure -> throw failure }, null, false,
        ) {
            override fun onConfigure(db: SQLiteDatabase) = callback.onConfigure(db)
            override fun onCreate(db: SQLiteDatabase) = callback.onCreate(db)
            override fun onOpen(db: SQLiteDatabase) = callback.onOpen(db)
            override fun close() {
                try {
                    super.close()
                } finally {
                    key.fill(0)
                }
            }
            override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = callback.onUpgrade(db, old, new)
            override fun onDowngrade(db: SQLiteDatabase, old: Int, new: Int) = callback.onDowngrade(db, old, new)
        }
    }
}
