package com.example.aftermath

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.aftermath.core.Preferences
import com.example.aftermath.core.database.Account
import com.example.aftermath.core.database.LedgerDatabase
import com.example.aftermath.data.backup.AutomaticBackupSecret
import com.example.aftermath.data.backup.AutomaticBackups
import com.example.aftermath.data.backup.BackupCadence
import com.example.aftermath.data.backup.BackupCipher
import com.example.aftermath.data.backup.BackupFiles
import com.example.aftermath.data.backup.BackupPasswordUnavailable
import com.example.aftermath.data.sms.SyncBarrier
import com.example.aftermath.domain.FinancialClock
import java.io.File
import java.time.Clock
import java.util.UUID
import javax.crypto.AEADBadTagException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupPasswordReuseTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val clock = FinancialClock(Clock.systemUTC())
    private val folder = File(context.cacheDir, "test-backup-password-${UUID.randomUUID()}")
    private val schedule = PreferenceDataStoreFactory.create(scope = scope) { File(folder, "schedule.preferences_pb") }
    private val preferences = Preferences(PreferenceDataStoreFactory.create(scope = scope) { File(folder, "app.preferences_pb") })
    private lateinit var db: LedgerDatabase
    private lateinit var archive: BackupFiles

    @Before fun prepare() {
        check(folder.mkdir())
        db = Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()
        archive = BackupFiles(context, db, preferences, SyncBarrier())
    }

    @After fun cleanUp() {
        db.close()
        scope.cancel()
        folder.deleteRecursively()
    }

    private fun backups() = AutomaticBackups(context, archive, clock, schedule)
    private fun archiveFile(name: String) = File(folder, "$name.afbackup")

    @Test fun savedPasswordEncryptsMultipleManualBackupsAcrossServiceInstances() = runBlocking {
        val first = backups()
        val initialArchive = archiveFile("first")
        assertFalse(first.status.first().hasPassword)
        assertTrue(runCatching { first.exportWithSavedPassword(Uri.fromFile(initialArchive)) }.exceptionOrNull()
            is BackupPasswordUnavailable)
        assertFalse(initialArchive.exists())

        val password = "test recovery password".toCharArray()
        first.setPassword(password)
        assertTrue(password.all { it == '\u0000' })
        val id = db.ledger().insertAccount(Account(bank = "Test", kind = "Account", suffix = "", name = "Before edit"))
        first.exportWithSavedPassword(Uri.fromFile(initialArchive))

        val restarted = backups()
        val newerArchive = archiveFile("second")
        assertTrue(restarted.status.first().hasPassword)
        db.ledger().updateAccount(requireNotNull(db.ledger().account(id)).copy(name = "After edit"))
        restarted.exportWithSavedPassword(Uri.fromFile(newerArchive))
        assertFalse(initialArchive.readBytes().contentEquals(newerArchive.readBytes()))
        val document = JSONObject(BackupCipher.decrypt(newerArchive.readBytes(), "test recovery password".toCharArray()).decodeToString())
        assertFalse(document.getJSONObject("preferences").has("secret"))

        restarted.restoreWithSavedPassword(Uri.fromFile(initialArchive))
        assertEquals("Before edit", db.ledger().account(id)?.name)
        assertTrue(restarted.status.first().hasPassword)
    }

    @Test fun existingAutomaticPasswordRemainsUsableAfterChangingAndStoppingSchedule() = runBlocking {
        val oldFolder = "content://test.documents/tree/primary%3ABackups"
        val password = "legacy backup password".toCharArray()
        val wrapped = AutomaticBackupSecret.seal(oldFolder, password)
        schedule.edit {
            it[stringPreferencesKey("folder")] = oldFolder
            it[stringPreferencesKey("cadence")] = BackupCadence.MONTHLY.name
            it[stringPreferencesKey("secret")] = wrapped
        }
        val saved = backups()
        assertTrue(saved.status.first().hasPassword)
        saved.setCadence(BackupCadence.WEEKLY)
        assertEquals(BackupCadence.WEEKLY, saved.status.first().cadence)
        saved.exportWithSavedPassword(Uri.fromFile(archiveFile("scheduled-password")))

        saved.setCadence(null)
        val stopped = backups()
        assertNull(stopped.status.first().cadence)
        assertTrue(stopped.status.first().hasPassword)
        val afterStopping = archiveFile("stopped")
        stopped.exportWithSavedPassword(Uri.fromFile(afterStopping))
        assertTrue(BackupCipher.decrypt(afterStopping.readBytes(), password).isNotEmpty())
    }

    @Test fun changingPasswordUsesNewSecretAndKeepsOldArchiveRecoverable() = runBlocking {
        val before = archiveFile("before-change")
        val after = archiveFile("after-change")
        val saved = backups()
        val id = db.ledger().insertAccount(Account(bank = "Test", kind = "Account", suffix = "", name = "Previous data"))
        saved.setPassword("previous recovery password".toCharArray())
        saved.exportWithSavedPassword(Uri.fromFile(before))
        db.ledger().updateAccount(requireNotNull(db.ledger().account(id)).copy(name = "Current data"))

        saved.setPassword("updated recovery password".toCharArray())
        saved.exportWithSavedPassword(Uri.fromFile(after))
        assertTrue(runCatching { saved.restoreWithSavedPassword(Uri.fromFile(before)) }.exceptionOrNull() is AEADBadTagException)
        assertEquals("Current data", db.ledger().account(id)?.name)
        archive.restore(Uri.fromFile(before), "previous recovery password".toCharArray())
        assertEquals("Previous data", db.ledger().account(id)?.name)
        saved.restoreWithSavedPassword(Uri.fromFile(after))
        assertEquals("Current data", db.ledger().account(id)?.name)
    }
}
