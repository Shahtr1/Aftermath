package com.example.aftermath

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.aftermath.core.DatabaseKey
import com.example.aftermath.core.database.Account
import com.example.aftermath.core.database.LedgerDatabase
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EncryptedDatabaseTest {
    @Test fun fileBackedLedgerReopensAndItsHeaderIsEncrypted() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "test-${UUID.randomUUID()}.db"
        val file = context.getDatabasePath(name)
        System.loadLibrary("sqlcipher")
        fun open() = Room.databaseBuilder(context, LedgerDatabase::class.java, name)
            .openHelperFactory(SupportOpenHelperFactory(DatabaseKey.load(context, name))).build()
        try {
            val first = open()
            val id = try {
                first.ledger().insertAccount(Account(bank = "Test", kind = "Account", suffix = "0001", name = "Synthetic"))
            } finally { first.close() }
            val reopened = open()
            try { assertEquals("Synthetic", reopened.ledger().account(id)?.name) }
            finally { reopened.close() }
            val header = ByteArray(16)
            file.inputStream().use { assertEquals(16, it.read(header)) }
            assertFalse(header.decodeToString().startsWith("SQLite format 3"))
        } finally {
            context.deleteDatabase(name)
            File(context.noBackupFilesDir, "$name.key").delete()
        }
    }
}
