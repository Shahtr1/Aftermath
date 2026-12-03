package com.example.aftermath

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.aftermath.core.database.LedgerDatabase
import com.example.aftermath.core.database.Review
import com.example.aftermath.core.database.SmsRecord
import com.example.aftermath.data.*
import com.example.aftermath.data.sms.*
import com.example.aftermath.domain.*
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.YearMonth
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LedgerIntegrationTest {
    private val moving = object : Clock() {
        var time = Instant.parse("2026-04-10T10:00:00Z")
        override fun instant() = time
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = fixed(time, zone)
    }
    private lateinit var db: LedgerDatabase
    private lateinit var ledger: Ledger
    private lateinit var sms: SmsIngestor

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LedgerDatabase::class.java).build()
        val clock = FinancialClock(moving)
        ledger = Ledger(db, clock, IciciParser())
        sms = SmsIngestor(db, IciciParser(), clock)
    }
    @After fun close() { db.close() }

    private fun message(id: Long, suffix: String, amount: String, action: String, reference: String) = BankSms(
        id, "AD-ICICIB", "Rs $amount $action ${if (action == "debited") "from" else "to"} A/c XX$suffix via UPI Ref $reference",
        moving.millis()
    )

    @Test fun activeDashboardObserverReceivesNewMonthlyBudget() = runBlocking {
        ledger.saveAccount(null, "Spending")
        ledger.selectAccount(ledger.dao.observeAccounts().first().single().id)
        withTimeout(5_000) {
            val initialDashboardSeen = CompletableDeferred<Unit>()
            val updated = async {
                ledger.observeDashboard()
                    .onEach { if (it.period == null) initialDashboardSeen.complete(Unit) }
                    .first { it.period?.amount == 3_000_000L }
            }
            initialDashboardSeen.await()
            ledger.updateBudget(YearMonth.from(ledger.today()), 3_000_000L, recurring = false)
            assertEquals(3_000_000.toBigInteger(), updated.await().allowance?.remaining)
        }
    }

    @Test fun matchedSmsUpdatesAnActiveBudgetAndNextMonthReservesTheBillAgain() = runBlocking {
        val sample = BankSms(9, "ICICIB", "Rs. 12,000.00 successfully debited from ICICI Bank A/c XX1234 " +
            "towards Example Rent via UPI on 10-Apr-26. UPI Ref 000000000009",
            moving.millis())
        val key = (IciciParser().parse(sample) as ParseResult.Payment).value.description
        assertEquals("Example Rent", key)
        sms.ingest(message(1, "1234", "10", "credited", "000000000001"))
        val account = ledger.dao.observeAccounts().first().single().id
        ledger.selectAccount(account)
        ledger.updateBudget(YearMonth.from(ledger.today()), 3_000_000, recurring = true)
        ledger.savePlannedBill(null, account, "Rent", 1_200_000, key)
        ledger.savePlannedBill(null, account, "Other bills", 300_000, null)
        withTimeout(5_000) {
            val reservedSeen = CompletableDeferred<Dashboard>()
            val updated = async {
                ledger.observeDashboard().onEach {
                    if (it.allowance?.bills?.reserved == 1_500_000.toBigInteger()) reservedSeen.complete(it)
                }.first { it.allowance?.bills?.reserved == 300_000.toBigInteger() }
            }
            val before = requireNotNull(reservedSeen.await().allowance)
            assertEquals(IngestOutcome.IMPORTED, sms.ingest(sample))
            val after = updated.await()
            val allowance = requireNotNull(after.allowance)
            assertEquals(before.availableToday, allowance.availableToday)
            assertEquals(before.remaining - 1_200_000.toBigInteger(), allowance.remaining)
            assertNotNull(after.plannedBills.single { it.bill.name == "Rent" }.automaticPaymentId)
        }
        moving.time = Instant.parse("2026-05-01T10:00:00Z")
        val next = ledger.dashboard()
        assertEquals(1_500_000.toBigInteger(), next.allowance?.bills?.reserved)
        assertTrue(next.plannedBills.all { it.paid.signum() == 0 })
    }

    @Test fun ambiguousMatchesNeedManualLinksAndPartialPaymentsRespectLedgerEdits() = runBlocking {
        ledger.saveAccount(null, "Spending")
        val account = ledger.dao.observeAccounts().first().single().id
        ledger.selectAccount(account)
        val today = ledger.today()
        ledger.updateBudget(YearMonth.from(today), 100_000, recurring = false)
        val bill = ledger.savePlannedBill(null, account, "Utilities", 12_000, "Example utility")
        suspend fun debit(amount: Long, description: String) {
            ledger.saveEntry(EntryDraft(account, amount, Direction.DEBIT, today, description, null))
        }
        debit(12_000, "example utility")
        debit(12_000, "EXAMPLE   UTILITY")
        debit(5_000, "Part payment")
        debit(9_000, "Remainder")
        val entries = ledger.search(EntryFilter()).first().associateBy { it.description }
        val partial = entries.getValue("Part payment").id
        val remainder = entries.getValue("Remainder").id
        assertEquals(12_000.toBigInteger(), ledger.dashboard().allowance?.bills?.reserved)
        ledger.assignPlannedBill(partial, bill)
        assertEquals(7_000.toBigInteger(), ledger.dashboard().allowance?.bills?.reserved)
        ledger.assignPlannedBill(remainder, bill)
        val paid = requireNotNull(ledger.dashboard().allowance)
        assertEquals(62_000.toBigInteger(), paid.remaining)
        assertEquals(26_000.toBigInteger(), paid.everydayDebitsToday)
        assertEquals(0.toBigInteger(), paid.bills.reserved)

        ledger.setIncluded(setOf(remainder), false)
        assertEquals(7_000.toBigInteger(), ledger.dashboard().allowance?.bills?.reserved)
        ledger.setIncluded(setOf(remainder), true)
        ledger.setDeleted(setOf(partial), true)
        assertEquals(3_000.toBigInteger(), ledger.dashboard().allowance?.bills?.reserved)
        ledger.setDeleted(setOf(partial), false)
        ledger.assignPlannedBill(partial, null)
        assertEquals(3_000.toBigInteger(), ledger.dashboard().allowance?.bills?.reserved)
        ledger.savePlannedBill(bill, account, "Utilities", 9_000, null)
        assertEquals(0.toBigInteger(), ledger.dashboard().allowance?.bills?.reserved)
        ledger.removePlannedBill(bill)
        assertTrue(ledger.dashboard().plannedBills.isEmpty())
        assertEquals(62_000.toBigInteger(), ledger.dashboard().allowance?.remaining)
    }

    @Test fun reservationsAreScopedToTheSpendingAccountAndAChargeCanPayOnlyOneBill() = runBlocking {
        ledger.saveAccount(null, "Spending")
        ledger.saveAccount(null, "Other")
        val (spending, other) = ledger.dao.observeAccounts().first().map { it.id }
        val today = ledger.today()
        ledger.selectAccount(spending)
        ledger.updateBudget(YearMonth.from(today), 100_000, recurring = false)
        val firstBill = ledger.savePlannedBill(null, spending, "First bill", 15_000, "Shared merchant")
        val secondBill = ledger.savePlannedBill(null, spending, "Second bill", 15_000, "Shared merchant")
        ledger.saveEntry(EntryDraft(spending, 15_000, Direction.DEBIT, today, "Shared merchant", null))
        ledger.saveEntry(EntryDraft(spending, 15_000, Direction.CREDIT, today, "Refund", null))
        ledger.saveEntry(EntryDraft(other, 15_000, Direction.DEBIT, today, "Shared merchant", null))
        val debit = ledger.search(EntryFilter(account = spending, direction = Direction.DEBIT)).first().single()
        val credit = ledger.search(EntryFilter(account = spending, direction = Direction.CREDIT)).first().single()

        assertEquals(30_000.toBigInteger(), ledger.dashboard().allowance?.bills?.reserved)
        assertTrue(runCatching { ledger.assignPlannedBill(credit.id, firstBill) }.isFailure)
        ledger.assignPlannedBill(debit.id, firstBill, onlyUnassigned = true)
        assertTrue(runCatching { ledger.assignPlannedBill(debit.id, secondBill, onlyUnassigned = true) }.isFailure)
        assertEquals(setOf(debit.id), ledger.dashboard().plannedBills.single { it.bill.id == firstBill }.manualPaymentIds)
        ledger.assignPlannedBill(debit.id, secondBill)
        val bills = ledger.dashboard().plannedBills.associateBy { it.bill.id }
        assertEquals(0.toBigInteger(), bills.getValue(firstBill).paid)
        assertEquals(15_000.toBigInteger(), bills.getValue(secondBill).paid)
        assertEquals(15_000.toBigInteger(), ledger.dashboard().allowance?.bills?.reserved)

        ledger.selectAccount(other)
        assertTrue(ledger.dashboard().plannedBills.isEmpty())
        assertEquals(85_000.toBigInteger(), ledger.dashboard().allowance?.remaining)
        assertTrue(runCatching { ledger.assignPlannedBill(debit.id, secondBill) }.isFailure)
        ledger.selectAccount(spending)
        assertEquals(15_000.toBigInteger(), ledger.dashboard().allowance?.bills?.reserved)
    }

    @Test fun creatingABillFromARecordedDebitLinksItOnceAndRejectsIneligiblePayments() = runBlocking {
        ledger.saveAccount(null, "Spending")
        val account = ledger.dao.observeAccounts().first().single().id
        ledger.selectAccount(account)
        val today = ledger.today()
        ledger.updateBudget(YearMonth.from(today), 100_000, recurring = false)
        ledger.saveEntry(EntryDraft(account, 15_000, Direction.DEBIT, today.minusMonths(1), "Previous rent", null))
        ledger.saveEntry(EntryDraft(account, 15_000, Direction.DEBIT, today, "Current rent", null))
        val entries = ledger.search(EntryFilter()).first().associateBy { it.description }
        val previous = entries.getValue("Previous rent").id
        val current = entries.getValue("Current rent").id
        assertTrue(runCatching { ledger.savePlannedBill(null, account, "Rent", 15_000, null, previous) }.isFailure)
        assertTrue(ledger.dashboard().plannedBills.isEmpty())

        val billId = ledger.savePlannedBill(null, account, "Rent", 15_000, null, current)
        val billStatus = ledger.dashboard().plannedBills.single()
        assertEquals(billId, billStatus.bill.id)
        assertEquals(setOf(current), billStatus.manualPaymentIds)
        assertEquals(0.toBigInteger(), billStatus.reserved)
        assertTrue(runCatching { ledger.savePlannedBill(null, account, "Duplicate", 15_000, null, current) }.isFailure)
        assertEquals(billId, ledger.dashboard().plannedBills.single().bill.id)

        ledger.removePlannedBill(billId)
        val auto = ledger.savePlannedBill(null, account, "Exact rule", 15_000, "Current rent")
        assertEquals(current, ledger.dashboard().plannedBills.single().automaticPaymentId)
        assertTrue(runCatching { ledger.savePlannedBill(null, account, "Another bill", 15_000, null, current) }.isFailure)
        assertEquals(auto, ledger.dashboard().plannedBills.single().bill.id)
    }

    @Test fun concurrentHistoricalAndLiveIngestionAndDeletionAreIdempotent() = runBlocking {
        val debit = message(1, "1234", "500", "debited", "000000000001")
        val outcomes = List(8) { index -> async { sms.ingest(debit.copy(providerId = if (index == 0) null else 1)) } }.awaitAll()
        assertEquals(1, outcomes.count { it == IngestOutcome.IMPORTED })
        val accountId = ledger.dao.observeAccounts().first().single().id
        ledger.selectAccount(accountId)
        ledger.updateBudget(YearMonth.of(2026, 4), 3_000_000, true)
        val id = ledger.search(EntryFilter()).first().single().id
        assertEquals(2_950_000.toBigInteger(), ledger.dashboard().allowance?.remaining)
        ledger.setDeleted(setOf(id), true)
        assertEquals(3_000_000.toBigInteger(), ledger.dashboard().allowance?.remaining)
        assertEquals(IngestOutcome.DUPLICATE, sms.ingest(debit))
        ledger.setDeleted(setOf(id), false)
        assertEquals(2_950_000.toBigInteger(), ledger.dashboard().allowance?.remaining)
        assertEquals(debit.body, ledger.dao.sms(requireNotNull(ledger.dao.entry(id)?.smsId))?.body)
        ledger.setDeleted(setOf(id), true)
        ledger.purge(id)
        assertEquals(IngestOutcome.DUPLICATE, sms.ingest(debit))
        assertTrue(ledger.search(EntryFilter(deleted = true)).first().isEmpty())
    }

    @Test fun correctionsAndMonthRolloverPreserveHistoricalAccountAndOriginalMessage() = runBlocking {
        val debit = message(1, "1234", "500", "debited", "000000000001")
        sms.ingest(debit)
        sms.ingest(message(2, "9876", "300", "credited", "000000000002"))
        val accounts = ledger.dao.observeAccounts().first()
        val primary = accounts[0].id
        ledger.selectAccount(primary)
        ledger.updateBudget(YearMonth.of(2026, 4), 3_000_000, true)
        val original = ledger.search(EntryFilter(account = primary)).first().single()
        ledger.saveEntry(EntryDraft(primary, 7_500, Direction.CREDIT, ledger.today(), "Corrected", "Test"),
            id = original.id, expectedModified = original.modifiedAt)
        assertEquals(IngestOutcome.DUPLICATE, sms.ingest(debit))
        assertEquals(3_007_500.toBigInteger(), ledger.dashboard().allowance?.remaining)
        assertEquals(1, ledger.dao.revisions(original.id).first().size)
        assertEquals(debit.body, ledger.dao.sms(requireNotNull(original.smsId))?.body)
        moving.time = Instant.parse("2026-07-02T10:00:00Z")
        ledger.dashboard()
        ledger.selectAccount(accounts[1].id)
        val july = ledger.dashboard()
        assertEquals(3_000_000.toBigInteger(), july.allowance?.remaining)
        assertEquals(listOf("2026-07", "2026-06", "2026-05", "2026-04"), ledger.dao.periods().first().map { it.month })
        assertEquals(primary, ledger.dao.period("2026-04")?.accountId)
        assertEquals(accounts[1].id, july.period?.accountId)
    }

    @Test fun alternateNotificationCannotBypassCorrectionOrPermanentDeletion() = runBlocking {
        val debit = message(1, "1234", "500", "debited", "000000000001")
        assertEquals(IngestOutcome.IMPORTED, sms.ingest(debit))
        val account = ledger.dao.observeAccounts().first().single().id
        val id = ledger.search(EntryFilter()).first().single().id
        ledger.saveEntry(EntryDraft(account, 7_500, Direction.CREDIT, ledger.today(), "Corrected", null), id = id)
        val alternate = debit.copy(providerId = 2, sender = "VM-ICICIB", receivedAt = debit.receivedAt + 1_000)
        assertEquals(IngestOutcome.REVIEW, sms.ingest(alternate))
        assertEquals(1, ledger.search(EntryFilter()).first().size)
        ledger.setDeleted(setOf(id), true)
        ledger.purge(id)
        val other = alternate.copy(providerId = 3, receivedAt = debit.receivedAt + 2_000, body = debit.body + ".")
        assertEquals(IngestOutcome.DUPLICATE, sms.ingest(other))
        assertTrue(ledger.search(EntryFilter()).first().isEmpty())
    }

    @Test fun parserUpgradeRecoversOnlyPreviouslyOpenReviewsAndIsIdempotent() = runBlocking {
        val dao = ledger.dao
        suspend fun archived(number: Int, body: String, status: String): Long {
            val id = dao.insertSms(SmsRecord(providerId = number.toLong(), fingerprint = number.toString(16).padStart(64, '0'),
                sender = "AD-ICICIB", body = body, receivedAt = moving.millis(), sentAt = null))
            dao.putReview(Review(id, "Old parser", 1, status))
            return id
        }
        val body = "ICICI Bank Acct XX1234 debited for Rs 12.50 on 09-Apr-26; TEST SHOP credited. UPI: 100000000001."
        val open = archived(1, body, "OPEN")
        val ignored = archived(2, body.replace("100000000001", "100000000002"), "IGNORED")
        val uncertain = archived(3, body.replace("UPI: 100000000001.", ""), "OPEN")
        assertEquals(1L, sms.upgradeOpenReviews())
        assertEquals(0L, sms.upgradeOpenReviews())
        assertEquals(body, dao.sms(open)?.body)
        assertEquals(Direction.DEBIT, dao.entryBySms(open)?.direction)
        assertEquals(1_250L, dao.entryBySms(open)?.amount)
        assertEquals("RESOLVED", dao.review(open)?.status)
        assertNull(dao.entryBySms(ignored))
        assertEquals("IGNORED", dao.review(ignored)?.status)
        assertNull(dao.entryBySms(uncertain))
        assertEquals(IciciParser().version, dao.review(uncertain)?.parserVersion)
    }

    @Test fun reviewedRupeeFirstDebitAffectsLedgerAndBudgetOnlyOnce() = runBlocking {
        val dao = ledger.dao
        val body = "Rs. 149.00 successfully debited from ICICI Bank A/c XX1234 towards EXAMPLE PAYEE via UPI. Avl Bal Rs 999.12."
        val archived = dao.insertSms(SmsRecord(providerId = 1, fingerprint = "a".repeat(64),
            sender = "ICICIB", body = body, receivedAt = moving.millis(), sentAt = null))
        dao.putReview(Review(archived, "Uncertain transaction amount", 2))
        assertEquals(1L, sms.upgradeOpenReviews())
        assertEquals(0L, sms.upgradeOpenReviews())
        val entry = requireNotNull(dao.entryBySms(archived))
        assertEquals(14_900L, entry.amount)
        assertEquals(Direction.DEBIT, entry.direction)
        assertEquals("EXAMPLE PAYEE", entry.description)
        assertEquals("UPI", entry.method)
        ledger.selectAccount(entry.accountId)
        ledger.updateBudget(YearMonth.from(ledger.today()), 50_000, recurring = true)
        assertEquals(35_100.toBigInteger(), ledger.dashboard().allowance?.remaining)
    }

    @Test fun subscriptionNoticeLeavesReviewWithoutBlockingTheCompletedDebit() = runBlocking {
        val dao = ledger.dao
        val notice = "Rs 149.00 will be debited from ICICI Bank Card XX1234 towards EXAMPLE SUBSCRIPTION via UPI."
        val archived = dao.insertSms(SmsRecord(providerId = 1, fingerprint = "b".repeat(64),
            sender = "ICICIB", body = notice, receivedAt = moving.millis(), sentAt = null))
        dao.putReview(Review(archived, "Transaction date after receipt", 2))
        assertEquals(0L, sms.upgradeOpenReviews())
        assertEquals("IGNORED", dao.review(archived)?.status)
        assertEquals(notice, dao.sms(archived)?.body)
        assertNull(dao.entryBySms(archived))
        assertEquals(IngestOutcome.IGNORED, sms.ingest(BankSms(1, "ICICIB", notice, moving.millis())))
        val completed = notice.replace("will be debited", "successfully debited")
        assertEquals(IngestOutcome.IMPORTED, sms.ingest(BankSms(2, "ICICIB", completed, moving.millis())))
        assertEquals(14_900L, ledger.search(EntryFilter()).first().single().amount)
    }

    @Test fun salaryCreditAndNegatedDebitsAreReprocessedWithoutDuplicateFinancialEffects() = runBlocking {
        val dao = ledger.dao
        suspend fun archive(number: Int, body: String): Long {
            val id = dao.insertSms(SmsRecord(providerId = number.toLong(),
                fingerprint = number.toString().repeat(64), sender = "ICICIB", body = body,
                receivedAt = moving.millis(), sentAt = null))
            dao.putReview(Review(id, "Missing or ambiguous account", 4))
            return id
        }
        val salary = archive(1, "ICICI Bank Acc XX123 is credited with salary of Rs. 1,250.50 on 09-Apr-26. Info: NEFT-EXAMPLE001. The Avl Bal Rs. 5,000.00.")
        val futureNegation = archive(2, "Rs 149.00 will not be debited from A/c XX1234.")
        val currentNegation = archive(3, "Rs 149.00 is not debited from A/c XX1234.")
        val upcomingDebit = archive(4, "Amount to be debited Rs. 149.00 from ICICI Bank Acc XX123.")
        assertEquals(1L, sms.upgradeOpenReviews())
        assertEquals(0L, sms.upgradeOpenReviews())
        val entry = requireNotNull(dao.entryBySms(salary))
        assertEquals(Direction.CREDIT, entry.direction)
        assertEquals(125_050L, entry.amount)
        assertEquals("NEFT-EXAMPLE001", entry.description)
        assertEquals("NEFT", entry.method)
        assertEquals("IGNORED", dao.review(futureNegation)?.status)
        assertEquals("IGNORED", dao.review(currentNegation)?.status)
        assertEquals("IGNORED", dao.review(upcomingDebit)?.status)
        assertEquals(1, ledger.search(EntryFilter()).first().size)
        ledger.selectAccount(entry.accountId)
        ledger.updateBudget(YearMonth.from(ledger.today()), 50_000, recurring = true)
        assertEquals(175_050.toBigInteger(), ledger.dashboard().allowance?.remaining)
    }

    @Test fun legacyUpiReferencesDistinguishSameAmountCreditsAndReversal() = runBlocking {
        val dao = ledger.dao
        val first = message(1, "1234", "149.00", "credited", "000000000101")
        assertEquals(IngestOutcome.IMPORTED, sms.ingest(first))
        val legacy = ledger.search(EntryFilter()).first().single()
        dao.updateEntry(legacy.copy(reference = null, parserVersion = 1))
        val debit = message(2, "1234", "149.00", "debited", "000000000102")
        assertEquals(IngestOutcome.IMPORTED, sms.ingest(debit))
        val reversal = message(3, "1234", "149.00", "credited", "000000000102")
            .let { it.copy(body = it.body + " reversal") }
        assertEquals(IngestOutcome.IMPORTED, sms.ingest(reversal))
        assertEquals(IngestOutcome.REVIEW, sms.ingest(first.copy(sender = "ICICIT")))
        val entries = ledger.search(EntryFilter()).first()
        assertEquals(2, entries.count { it.direction == Direction.CREDIT })
        assertEquals(1, entries.count { it.direction == Direction.DEBIT })
    }

    @Test fun neftReceiptLinksToUniqueDebitAfterOutOfOrderImport() = runBlocking {
        val dao = ledger.dao
        val debitBody = "ICICI Bank Acc XX123 debited Rs. 1,234.56 on 10-Apr-26 Info: *NEFT* EXAMPLE."
        val debit = BankSms(1, "ICICIB", debitBody, moving.millis())
        val confirmationBody = "ICICI Bank NEFT transaction with reference number AB10000000000001 for Rs. 1,234.56 " +
            "has been credited to the beneficiary account on 10-04-2026 at 16:00:00."
        val receipt = BankSms(2, "ICICIB", confirmationBody, debit.receivedAt + 1_800_000)
        assertEquals(IngestOutcome.REVIEW, sms.ingest(receipt))
        val review = dao.reviews().first().single()
        assertEquals(IngestOutcome.IMPORTED, sms.ingest(debit))
        sms.upgradeOpenReviews(retryPendingNeft = true)
        val entry = ledger.search(EntryFilter()).first().single()
        assertEquals("AB10000000000001", entry.reference)
        assertEquals(123_456L, entry.amount)
        assertEquals(Direction.DEBIT, entry.direction)
        assertEquals("RESOLVED", dao.review(review.smsId)?.status)
        assertEquals(IngestOutcome.DUPLICATE, sms.ingest(receipt.copy(sender = "ICICIT")))
        assertEquals(1, ledger.search(EntryFilter()).first().size)
        assertEquals(1, dao.revisions(entry.id).first().size)
    }

    @Test fun neftReceiptWithTwoPossibleDebitsStaysInReview() = runBlocking {
        val body = "ICICI Bank Acc XX123 debited Rs. 1,234.56 on 10-Apr-26 Info: *NEFT* EXAMPLE."
        val debit = BankSms(1, "ICICIB", body, moving.millis())
        assertEquals(IngestOutcome.IMPORTED, sms.ingest(debit))
        assertEquals(IngestOutcome.IMPORTED, sms.ingest(debit.copy(providerId = 2, body = body.replace("XX123", "XX456"))))
        val receipt = BankSms(3, "ICICIB",
            "ICICI Bank NEFT transaction with reference number AB10000000000002 for Rs. 1,234.56 " +
                "has been credited to the beneficiary account on 10-04-2026 at 16:00:00.", debit.receivedAt + 1_800_000)
        assertEquals(IngestOutcome.REVIEW, sms.ingest(receipt))
        assertEquals(1, ledger.dao.reviews().first().size)
        assertEquals(2, ledger.search(EntryFilter()).first().size)
    }

    @Test fun ambiguousAmountsMakeExactlyOneFinancialEffectAfterResolution() = runBlocking {
        val ambiguous = BankSms(1, "ICICIB", "Rs 100 debited by INR 200 from A/c XX1234", moving.millis())
        assertEquals(IngestOutcome.REVIEW, sms.ingest(ambiguous))
        assertTrue(ledger.search(EntryFilter()).first().isEmpty())
        ledger.saveAccount(null, "Synthetic account")
        val account = ledger.dao.observeAccounts().first().single()
        ledger.selectAccount(account.id)
        ledger.updateBudget(YearMonth.from(ledger.today()), 50_000, false)
        val reviewId = ledger.dao.reviews().first().single().smsId
        val draft = EntryDraft(account.id, 10_000, Direction.DEBIT, ledger.today(), "Reviewed", null)
        ledger.saveEntry(draft, reviewId = reviewId)
        ledger.saveEntry(draft, reviewId = reviewId)
        assertEquals(40_000.toBigInteger(), ledger.dashboard().allowance?.remaining)
        assertTrue(ledger.dao.reviews().first().isEmpty())
    }
}
