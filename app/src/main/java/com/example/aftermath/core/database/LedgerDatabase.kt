package com.example.aftermath.core.database

import androidx.room.*
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

private const val PENDING_SMS_STATUSES = "('PENDING', 'WAITING_FOR_INBOX', 'BLOCKED_PERMISSION', 'RETRYING')"

@Database(
    entities = [Account::class, SmsRecord::class, Entry::class, EntryRevision::class, Review::class,
        Tombstone::class, BudgetPeriod::class, BudgetRevision::class, Configuration::class, SyncState::class,
        PlannedBill::class, PlannedBillPayment::class, PendingSmsAlert::class],
    version = 3,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
    exportSchema = true
)
abstract class LedgerDatabase : RoomDatabase() {
    abstract fun ledger(): LedgerDao
}

@Dao
interface LedgerDao {
    @Query("SELECT * FROM accounts ORDER BY id") fun observeAccounts(): Flow<List<Account>>
    @Query("SELECT * FROM accounts WHERE id = :id") suspend fun account(id: Long): Account?
    @Query("SELECT * FROM accounts WHERE bank = :bank AND kind = :kind AND suffix = :suffix")
    suspend fun candidates(bank: String, kind: String, suffix: String): List<Account>
    @Insert suspend fun insertAccount(account: Account): Long
    @Update suspend fun updateAccount(account: Account)

    @Query("SELECT * FROM sms WHERE fingerprint = :key") suspend fun smsByFingerprint(key: String): SmsRecord?
    @Query("SELECT * FROM sms WHERE id = :id") suspend fun sms(id: Long): SmsRecord?
    @Insert suspend fun insertSms(sms: SmsRecord): Long
    @Query("DELETE FROM sms WHERE id = :id") suspend fun deleteSms(id: Long)

    @Query("SELECT * FROM entries WHERE id = :id") suspend fun entry(id: Long): Entry?
    @Query("SELECT * FROM entries WHERE id = :id") fun watchEntry(id: Long): Flow<Entry?>
    @Query("SELECT * FROM entries WHERE smsId = :id") suspend fun entryBySms(id: Long): Entry?
    @Query("SELECT EXISTS(SELECT 1 FROM entries e JOIN sms s ON s.id = e.smsId WHERE e.reference = :reference AND (e.direction = :direction OR e.edited = 1) AND s.receivedAt BETWEEN :from AND :until)")
    suspend fun hasNearbyReference(reference: String, direction: com.example.aftermath.domain.Direction, from: Long, until: Long): Boolean
    @Query("""
        SELECT e.* FROM entries e JOIN accounts a ON a.id = e.accountId JOIN sms s ON s.id = e.smsId
        WHERE a.bank = :bank AND e.direction = 'DEBIT' AND e.method = 'NEFT' AND e.amount = :amount
        AND (e.reference = :reference OR (e.reference IS NULL AND e.edited = 0 AND e.day = :day
             AND s.receivedAt BETWEEN :from AND :until))
    """)
    suspend fun neftDebitsForConfirmation(bank: String, amount: Long, reference: String, day: Long, from: Long, until: Long): List<Entry>
    @Query("SELECT * FROM entries WHERE accountId = :account AND day = :day AND amount = :amount AND direction = :direction AND smsId IS NOT NULL")
    suspend fun sameValue(account: Long, day: Long, amount: Long, direction: com.example.aftermath.domain.Direction): List<Entry>
    @Query("SELECT * FROM entries WHERE accountId = :account AND included = 1 AND deletedAt IS NULL AND day BETWEEN :first AND :last")
    suspend fun budgetEntries(account: Long, first: Long, last: Long): List<Entry>
    @Query("SELECT * FROM entries WHERE deletedAt IS NULL AND included = 1 AND accountId = :account AND day <= :through ORDER BY day")
    suspend fun analyticsEntries(account: Long, through: Long): List<Entry>
    @Query("SELECT description, day, amount FROM entries WHERE deletedAt IS NULL AND included = 1 AND accountId = :account AND direction = 'DEBIT' AND day <= :through AND length(trim(description)) >= 3 ORDER BY day")
    fun watchObservedCharges(account: Long, through: Long): Flow<List<com.example.aftermath.domain.ObservedCharge>>
    @Query("SELECT * FROM entries WHERE deletedAt IS NULL ORDER BY day DESC, id DESC LIMIT 5")
    suspend fun recent(): List<Entry>
    @Query("SELECT MIN(day) FROM entries WHERE deletedAt IS NULL") fun oldest(): Flow<Long?>
    @RawQuery(observedEntities = [Entry::class, SmsRecord::class, Account::class])
    fun search(query: SupportSQLiteQuery): Flow<List<Entry>>
    @Insert suspend fun insertEntry(entry: Entry): Long
    @Update suspend fun updateEntry(entry: Entry)
    @Query("DELETE FROM entries WHERE id = :id") suspend fun deleteEntry(id: Long)

    @Insert suspend fun revise(revision: EntryRevision)
    @Query("SELECT * FROM entry_revisions WHERE entryId = :id ORDER BY id")
    fun revisions(id: Long): Flow<List<EntryRevision>>

    @Upsert suspend fun putReview(review: Review)
    @Query("SELECT * FROM review WHERE smsId = :id") suspend fun review(id: Long): Review?
    @Query("SELECT * FROM review WHERE status = 'OPEN' ORDER BY smsId DESC") fun reviews(): Flow<List<Review>>
    @Query("SELECT COUNT(*) FROM review WHERE status = 'OPEN'") suspend fun reviewCount(): Int
    @Query("""
        SELECT smsId FROM review WHERE status = 'OPEN' AND smsId > :after
        AND (parserVersion < :version OR (:retryPendingNeft AND reason = 'Waiting for matching NEFT debit'))
        ORDER BY smsId LIMIT 100
    """)
    suspend fun retryableReviews(version: Int, after: Long, retryPendingNeft: Boolean): List<Long>
    @Query("SELECT COUNT(*) FROM entries WHERE smsId IS NOT NULL AND deletedAt IS NULL")
    fun activeSmsCount(): Flow<Int>
    @Query("SELECT EXISTS(SELECT 1 FROM tombstones WHERE fingerprint = :key)") suspend fun tombstoned(key: String): Boolean
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun tombstone(value: Tombstone)

    @Query("SELECT * FROM periods WHERE month = :month") suspend fun period(month: String): BudgetPeriod?
    @Query("SELECT * FROM periods ORDER BY month DESC") fun periods(): Flow<List<BudgetPeriod>>
    @Upsert suspend fun putPeriod(period: BudgetPeriod)
    @Query("SELECT * FROM planned_bills WHERE accountId = :account ORDER BY name COLLATE NOCASE, id")
    suspend fun plannedBills(account: Long): List<PlannedBill>
    @Query("SELECT * FROM planned_bills WHERE id = :id") suspend fun plannedBill(id: Long): PlannedBill?
    @Insert suspend fun insertPlannedBill(bill: PlannedBill): Long
    @Update suspend fun updatePlannedBill(bill: PlannedBill)
    @Delete suspend fun deletePlannedBill(bill: PlannedBill)
    @Query("""
        SELECT p.* FROM planned_bill_payments p JOIN entries e ON e.id = p.entryId
        WHERE e.accountId = :account AND e.day BETWEEN :first AND :last
    """)
    suspend fun plannedBillPayments(account: Long, first: Long, last: Long): List<PlannedBillPayment>
    @Upsert suspend fun linkPlannedBillPayment(payment: PlannedBillPayment)
    @Query("DELETE FROM planned_bill_payments WHERE entryId = :entry") suspend fun unlinkPlannedBillPayment(entry: Long)
    @Insert suspend fun budgetRevision(revision: BudgetRevision)
    @Query("SELECT * FROM budget_revisions ORDER BY id DESC") fun budgetRevisions(): Flow<List<BudgetRevision>>
    @Query("SELECT * FROM configuration WHERE id = 1") suspend fun configuration(): Configuration?
    @Upsert suspend fun configure(configuration: Configuration)
    @Query("SELECT * FROM sync_state WHERE id = 1") suspend fun sync(): SyncState?
    @Query("SELECT * FROM sync_state WHERE id = 1") fun observeSync(): Flow<SyncState?>
    @Upsert suspend fun saveSync(state: SyncState)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSmsAlert(alert: PendingSmsAlert): Long

    @Query("SELECT * FROM sms_alerts WHERE id = :id")
    suspend fun smsAlert(id: String): PendingSmsAlert?

    @Query("SELECT * FROM sms_alerts WHERE status IN $PENDING_SMS_STATUSES ORDER BY receivedAt, id")
    suspend fun pendingSmsAlerts(): List<PendingSmsAlert>

    @Query("SELECT * FROM sms_alerts WHERE providerId = :providerId AND status NOT IN $PENDING_SMS_STATUSES LIMIT 1")
    suspend fun completedSmsAlertForProvider(providerId: Long): PendingSmsAlert?

    @Update
    suspend fun updateSmsAlert(alert: PendingSmsAlert)

    @Query("DELETE FROM sms_alerts WHERE status NOT IN $PENDING_SMS_STATUSES AND updatedAt < :before")
    suspend fun deleteFinishedSmsAlerts(before: Long)

    @Query("""
        UPDATE sms_alerts SET status = 'EXPIRED', updatedAt = :checkedAt
        WHERE status IN $PENDING_SMS_STATUSES AND receivedAt < :before
    """)
    suspend fun markUnavailableSmsAlerts(before: Long, checkedAt: Long)

    @Query("SELECT * FROM sms_alerts ORDER BY receivedAt DESC, id LIMIT 5")
    fun observeLatestSmsAlerts(): Flow<List<PendingSmsAlert>>

    @Query("SELECT COUNT(*) FROM sms_alerts WHERE status IN $PENDING_SMS_STATUSES")
    fun observePendingSmsAlertCount(): Flow<Int>
}
