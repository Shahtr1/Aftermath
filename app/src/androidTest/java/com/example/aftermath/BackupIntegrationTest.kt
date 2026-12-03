package com.example.aftermath

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.aftermath.core.Preferences
import com.example.aftermath.core.database.LedgerDatabase
import com.example.aftermath.data.EntryDraft
import com.example.aftermath.data.EntryFilter
import com.example.aftermath.data.Ledger
import com.example.aftermath.data.backup.BackupCipher
import com.example.aftermath.data.backup.BackupFiles
import com.example.aftermath.data.sms.BankSms
import com.example.aftermath.data.sms.IciciParser
import com.example.aftermath.data.sms.IngestOutcome
import com.example.aftermath.data.sms.SmsIngestor
import com.example.aftermath.data.sms.SyncBarrier
import com.example.aftermath.domain.Direction
import com.example.aftermath.domain.FinancialClock
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupIntegrationTest {
    @Test fun archiveRestoresCorrectionsAndDeletionAndInvalidPasswordPreservesLedger() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val stem = "backup-test-${UUID.randomUUID()}"
        val data = File(context.cacheDir, "$stem.afbackup")
        val prefsFile = File(context.cacheDir, "$stem.preferences_pb")
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val prefs = Preferences(PreferenceDataStoreFactory.create(scope = scope) { prefsFile })
        val db = Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()
        val clock = FinancialClock(Clock.fixed(Instant.parse("2026-04-10T10:00:00Z"), ZoneOffset.UTC))
        val ledger = Ledger(db, clock, IciciParser())
        val ingestor = SmsIngestor(db, IciciParser(), clock)
        val archive = BackupFiles(context, db, prefs, SyncBarrier())
        val uri = Uri.fromFile(data)
        val sample = BankSms(1, "AD-ICICIB", "Rs 50 debited from A/c XX1111. UPI Ref 100001", clock.now())
        try {
            ingestor.ingest(sample)
            val account = ledger.dao.observeAccounts().first().single().id
            ledger.selectAccount(account)
            val month = YearMonth.from(ledger.today())
            ledger.updateBudget(month, 100_000, true)
            val original = ledger.search(EntryFilter()).first().single()
            ledger.saveEntry(EntryDraft(account, 4_321, Direction.CREDIT, ledger.today(), "Synthetic edit", null), id = original.id)
            ledger.setDeleted(setOf(original.id), true)
            val bill = ledger.savePlannedBill(null, account, "Synthetic rent", 3_000, null)
            ledger.saveEntry(EntryDraft(account, 2_000, Direction.DEBIT, ledger.today(), "Rent payment", null))
            val payment = ledger.search(EntryFilter()).first().single().id
            ledger.assignPlannedBill(payment, bill)
            prefs.set("widget.private", true)
            archive.export(uri, "portable passphrase".toCharArray())
            assertFalse(data.readBytes().decodeToString().contains(sample.body))
            ledger.purge(original.id)
            ledger.updateBudget(month, 1, false)
            prefs.set("widget.private", false)
            val failed = runCatching { archive.restore(uri, "invalid passphrase".toCharArray()) }
            assertTrue(failed.isFailure)
            assertEquals(1L, ledger.dashboard().period?.amount)
            archive.restore(uri, "portable passphrase".toCharArray())
            val restored = ledger.search(EntryFilter(deleted = true)).first().single()
            assertEquals(4_321L, restored.amount)
            assertEquals(Direction.CREDIT, restored.direction)
            assertEquals(sample.body, ledger.dao.sms(requireNotNull(restored.smsId))?.body)
            assertEquals(listOf("Edited", "Deleted"), ledger.dao.revisions(restored.id).first().map { it.action })
            assertEquals(IngestOutcome.DUPLICATE, ingestor.ingest(sample))
            val dashboard = ledger.dashboard()
            assertEquals(98_000.toBigInteger(), dashboard.allowance?.remaining)
            assertEquals(1_000.toBigInteger(), dashboard.allowance?.bills?.reserved)
            assertEquals(setOf(payment), dashboard.plannedBills.single().manualPaymentIds)
            assertEquals(true, prefs.values.first()[booleanPreferencesKey("widget.private")])

            val legacy = JSONObject(BackupCipher.decrypt(data.readBytes(), "portable passphrase".toCharArray()).decodeToString())
            legacy.put("version", 1)
            legacy.remove("planned_bills")
            legacy.remove("planned_bill_payments")
            data.writeBytes(BackupCipher.encrypt(legacy.toString().encodeToByteArray(), "portable passphrase".toCharArray()))
            archive.restore(uri, "portable passphrase".toCharArray())
            assertTrue(ledger.dashboard().plannedBills.isEmpty())
            assertEquals(98_000.toBigInteger(), ledger.dashboard().allowance?.remaining)
        } finally {
            db.close()
            scope.cancel()
            data.delete()
            prefsFile.delete()
        }
    }
}
