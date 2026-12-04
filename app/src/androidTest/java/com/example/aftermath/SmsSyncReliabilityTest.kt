package com.example.aftermath

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.aftermath.core.database.LedgerDatabase
import com.example.aftermath.data.sms.AlertWorkResult
import com.example.aftermath.data.sms.BankSms
import com.example.aftermath.data.sms.IciciParser
import com.example.aftermath.data.sms.SmsInbox
import com.example.aftermath.data.sms.SmsIngestor
import com.example.aftermath.data.sms.SmsSync
import com.example.aftermath.data.sms.SyncBarrier
import com.example.aftermath.domain.FinancialClock
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SmsSyncReliabilityTest {
    private val now = Instant.parse("2026-04-10T10:00:00Z")
    private val clock = FinancialClock(Clock.fixed(now, ZoneOffset.UTC))
    private val inbox = FakeInbox()
    private lateinit var database: LedgerDatabase
    private lateinit var sync: SmsSync

    @Before fun setup() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), LedgerDatabase::class.java
        ).build()
        sync = newSync()
    }

    @After fun close() {
        database.close()
    }

    @Test fun alertRemainsPendingUntilItsLateInboxRowIsImported() = runBlocking {
        val sms = payment(1, amount = 251)
        val alert = record(sms)

        assertEquals(AlertWorkResult.RETRY, sync.reconcileAlert(alert))
        assertEquals("WAITING_FOR_INBOX", database.ledger().smsAlert(alert)?.status)
        assertEquals(0, database.ledger().activeSmsCount().first())

        inbox.messages = listOf(sms)
        val restarted = newSync()

        assertEquals(AlertWorkResult.COMPLETE, restarted.reconcileAlert(alert))
        assertEquals("IMPORTED", database.ledger().smsAlert(alert)?.status)
        assertEquals(25_100L, database.ledger().recent().single().amount)
    }

    @Test fun replayingAHandledAlertSkipsTheInboxAndDoesNotDoubleSpend() = runBlocking {
        val sms = payment(1, amount = 251)
        inbox.messages = listOf(sms)
        val alert = record(sms)
        assertEquals(AlertWorkResult.COMPLETE, sync.reconcileAlert(alert))
        val scans = inbox.scans

        val replay = record(sms.copy(receivedAt = sms.receivedAt + 5_000))
        assertEquals(alert, replay)
        assertEquals(AlertWorkResult.COMPLETE, sync.reconcileAlert(replay))
        assertEquals(scans, inbox.scans)

        assertTrue(sync.run(full = true))
        assertEquals(1, database.ledger().activeSmsCount().first())
        assertEquals(25_100L, database.ledger().recent().single().amount)
    }

    @Test fun oneAlertHandlingDoesNotAcknowledgeAnotherAlert() = runBlocking {
        val firstSms = payment(1, amount = 251)
        val secondSms = payment(2, amount = 340)
        val firstAlert = record(firstSms)
        val secondAlert = record(secondSms)
        inbox.messages = listOf(firstSms)

        val firstResult = async { sync.reconcileAlert(firstAlert) }
        val secondResult = async { sync.reconcileAlert(secondAlert) }
        assertEquals(AlertWorkResult.COMPLETE, firstResult.await())
        assertEquals(AlertWorkResult.RETRY, secondResult.await())
        assertEquals(listOf(secondAlert), database.ledger().pendingSmsAlerts().map { it.id })

        inbox.messages = listOf(firstSms, secondSms)
        assertEquals(AlertWorkResult.COMPLETE, sync.reconcileAlert(secondAlert))
        assertTrue(database.ledger().pendingSmsAlerts().isEmpty())
        assertEquals(listOf(25_100L, 34_000L), database.ledger().recent().map { it.amount }.sorted())
    }

    @Test fun blockedInboxPermissionPreservesThePendingAlert() = runBlocking {
        val sms = payment(1)
        inbox.messages = listOf(sms)
        inbox.readable = false
        val alert = record(sms)

        assertEquals(AlertWorkResult.BLOCKED, sync.reconcileAlert(alert))
        assertEquals("BLOCKED_PERMISSION", database.ledger().smsAlert(alert)?.status)
        assertEquals(0, inbox.scans)
        assertEquals(0, database.ledger().activeSmsCount().first())

        inbox.readable = true
        assertEquals(AlertWorkResult.COMPLETE, sync.reconcileAlert(alert))
        assertEquals(1, database.ledger().activeSmsCount().first())
    }

    @Test fun providerFailureDoesNotFinishTheAlert() = runBlocking {
        val sms = payment(1)
        val alert = record(sms)
        inbox.failReads = true

        assertEquals(AlertWorkResult.RETRY, sync.reconcileAlert(alert))
        assertEquals("RETRYING", database.ledger().smsAlert(alert)?.status)
        assertEquals(0, database.ledger().activeSmsCount().first())

        inbox.failReads = false
        inbox.messages = listOf(sms)
        assertEquals(AlertWorkResult.COMPLETE, sync.reconcileAlert(alert))
        assertEquals("IMPORTED", database.ledger().smsAlert(alert)?.status)
    }

    @Test fun recentCatchUpFindsAnUnannouncedRowBehindTheCursor() = runBlocking {
        val missed = payment(11, amount = 251)
        val newer = payment(12).copy(sender = "OTHER")
        inbox.messages = listOf(newer)
        assertTrue(sync.run(full = false))
        assertEquals(12L, database.ledger().sync()?.cursor)

        inbox.messages = listOf(missed, newer)
        assertTrue(sync.run(full = false, recoverRecent = true))
        assertEquals(25_100L, database.ledger().recent().single().amount)
        assertEquals(12L, database.ledger().sync()?.cursor)
        assertTrue(sync.run(full = false, recoverRecent = true))
        assertEquals(1, database.ledger().activeSmsCount().first())
    }

    @Test fun oldMissingAlertIsMarkedUnavailableAfterAFullScanSucceeds() = runBlocking {
        val sms = payment(1).copy(receivedAt = now.minusSeconds(8 * 86_400).toEpochMilli())
        val alert = record(sms)
        inbox.failReads = true
        assertEquals(false, sync.run(full = true))
        assertEquals("PENDING", database.ledger().smsAlert(alert)?.status)
        inbox.failReads = false
        assertTrue(sync.run(full = true))
        assertEquals("EXPIRED", database.ledger().smsAlert(alert)?.status)

        inbox.messages = listOf(sms)
        assertTrue(sync.run(full = false))
        assertEquals(1, database.ledger().activeSmsCount().first())
    }

    private fun newSync() = SmsSync(
        database, inbox, SmsIngestor(database, IciciParser(), clock), clock, SyncBarrier()
    )

    private suspend fun record(sms: BankSms) =
        sync.recordAlert(sms.sender, sms.body, sms.sentAt, sms.receivedAt)

    private fun payment(id: Long, amount: Int = 250): BankSms {
        val receivedAt = now.toEpochMilli()
        val reference = id.toString().padStart(12, '0')
        return BankSms(
            id, "AD-ICICIB", "Rs $amount debited from A/c XX1234 via UPI Ref $reference",
            receivedAt, sentAt = receivedAt - 1_000
        )
    }

    private class FakeInbox : SmsInbox {
        var readable = true
        var failReads = false
        var messages = emptyList<BankSms>()
        var scans = 0
            private set

        override fun canRead() = readable

        override suspend fun scan(after: Long, process: suspend (BankSms) -> Unit) {
            scanMessages(messages.filter { requireNotNull(it.providerId) > after }, process)
        }

        override suspend fun scanRecent(since: Long, process: suspend (BankSms) -> Unit) {
            scanMessages(messages.filter { it.receivedAt >= since }, process)
        }

        private suspend fun scanMessages(rows: List<BankSms>, process: suspend (BankSms) -> Unit) {
            scans++
            if (failReads) throw IOException("Synthetic inbox failure")
            rows.sortedBy { it.providerId }.forEach { process(it) }
        }
    }
}
