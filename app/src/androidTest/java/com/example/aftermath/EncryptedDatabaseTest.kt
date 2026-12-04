package com.example.aftermath

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.aftermath.core.DatabaseKey
import com.example.aftermath.core.database.Account
import com.example.aftermath.core.database.LedgerDatabase
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EncryptedDatabaseTest {
    @Test fun encryptedVersionOneLedgerMigratesWithExistingRecords() = runBlocking {
        assertEncryptedMigration(1)
    }

    @Test fun encryptedVersionTwoLedgerMigratesWithExistingRecords() = runBlocking {
        assertEncryptedMigration(2)
    }

    private suspend fun assertEncryptedMigration(version: Int) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-${UUID.randomUUID()}.db"
        System.loadLibrary("sqlcipher")
        val key = DatabaseKey.load(context, name)
        try {
            val asset = "${LedgerDatabase::class.java.name}/$version.json"
            val schema = InstrumentationRegistry.getInstrumentation().context.assets.open(asset).bufferedReader()
                .use { JSONObject(it.readText()).getJSONObject("database") }
            val configuration = SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        val entities = schema.getJSONArray("entities")
                        for (index in 0 until entities.length()) {
                            val entity = entities.getJSONObject(index)
                            val table = entity.getString("tableName")
                            db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                            entity.optJSONArray("indices")?.let { indices ->
                                for (i in 0 until indices.length()) {
                                    db.execSQL(indices.getJSONObject(i).getString("createSql").replace("\${TABLE_NAME}", table))
                                }
                            }
                        }
                        val queries = schema.getJSONArray("setupQueries")
                        for (index in 0 until queries.length()) db.execSQL(queries.getString(index))
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
                        error("The fixture opens at version $version")
                }).build()
            SupportOpenHelperFactory(key.copyOf()).create(configuration).use { helper ->
                val db = helper.writableDatabase
                db.execSQL("INSERT INTO accounts (id, bank, kind, suffix, name) VALUES (1, 'Test', 'Account', '0001', 'Existing account')")
                db.execSQL("INSERT INTO periods (month, accountId, amount) VALUES ('2026-04', 1, 100000)")
                db.execSQL("""INSERT INTO entries (id, accountId, amount, direction, day, description, included, edited, createdAt, modifiedAt)
                    VALUES (1, 1, 500, 'DEBIT', 20554, 'Existing debit', 1, 0, 1, 1)""")
                db.execSQL("""INSERT INTO sync_state (id, cursor, scanned, imported, reviewed, duplicates, status, lastSuccess)
                    VALUES (1, 54, 5, 1, 0, 0, 'Up to date', 1)""")
                if (version == 2) {
                    db.execSQL("""INSERT INTO planned_bills (id, accountId, name, amount)
                        VALUES (1, 1, 'Existing bill', 500)""")
                }
            }
            val migrated = Room.databaseBuilder(context, LedgerDatabase::class.java, name)
                .openHelperFactory(SupportOpenHelperFactory(key.copyOf())).build()
            try {
                assertEquals("Existing account", migrated.ledger().account(1)?.name)
                assertEquals("Existing debit", migrated.ledger().entry(1)?.description)
                assertEquals(100_000L, migrated.ledger().period("2026-04")?.amount)
                assertEquals(54L, migrated.ledger().sync()?.cursor)
                val planned = migrated.ledger().plannedBills(1)
                if (version == 2) assertEquals("Existing bill", planned.single().name)
                else assertTrue(planned.isEmpty())
                assertTrue(migrated.ledger().pendingSmsAlerts().isEmpty())
            } finally { migrated.close() }
        } finally {
            key.fill(0)
            context.deleteDatabase(name)
            File(context.noBackupFilesDir, "$name.key").delete()
        }
    }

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
