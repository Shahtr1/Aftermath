package com.example.aftermath.data

import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import com.example.aftermath.core.database.*
import com.example.aftermath.domain.*
import com.example.aftermath.data.sms.BankSms
import com.example.aftermath.data.sms.IciciParser
import com.example.aftermath.data.sms.ParseResult
import com.example.aftermath.data.sms.paymentFingerprint
import java.math.BigInteger
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.mapLatest
import org.json.JSONObject

data class Dashboard(
    val day: LocalDate,
    val config: Configuration,
    val period: BudgetPeriod?,
    val allowance: Allowance?,
    val recent: List<Entry>,
    val reviewCount: Int,
    val plannedBills: List<PlannedBillStatus> = emptyList()
)

data class EntryDraft(
    val accountId: Long, val amount: Long, val direction: Direction,
    val day: LocalDate, val description: String, val category: String?
)

data class EntryFilter(
    val text: String = "", val from: LocalDate? = null, val until: LocalDate? = null,
    val account: Long? = null, val direction: Direction? = null,
    val minimum: Long? = null, val maximum: Long? = null, val included: Boolean? = null,
    val edited: Boolean = false, val manual: Boolean = false, val deleted: Boolean = false,
    val limit: Int = 150
)

@Singleton
class Ledger @Inject constructor(
    private val db: LedgerDatabase, private val clock: FinancialClock, private val bankParser: IciciParser
) {
    val dao get() = db.ledger()
    fun today() = clock.today()

    suspend fun initializePeriods() = db.withTransaction { initializeLocked() }

    private suspend fun initializeLocked() {
        val config = dao.configuration() ?: return
        val recurring = config.recurring ?: return
        val account = config.accountId ?: return
        val month = YearMonth.from(today())
        var next = config.initializedThrough?.let(YearMonth::parse)?.plusMonths(1) ?: month
        if (next > month) return
        while (next <= month) {
            val key = next.toString()
            if (dao.period(key) == null) {
                dao.putPeriod(BudgetPeriod(key, account, recurring))
                dao.budgetRevision(BudgetRevision(month = key, accountId = account, previousAccountId = null,
                    oldAmount = null, amount = recurring, at = clock.now(), action = "Initialized"))
            }
            next = next.plusMonths(1)
        }
        dao.configure(config.copy(initializedThrough = month.toString()))
    }

    suspend fun selectAccount(id: Long) = db.withTransaction {
        requireNotNull(dao.account(id))
        initializeLocked()
        val config = dao.configuration() ?: Configuration()
        if (config.accountId == id) return@withTransaction
        dao.configure(config.copy(accountId = id))
        val current = YearMonth.from(today()).toString()
        dao.period(current)?.let {
            dao.putPeriod(it.copy(accountId = id))
            dao.budgetRevision(BudgetRevision(month = current, accountId = id, previousAccountId = it.accountId,
                oldAmount = it.amount, amount = it.amount, at = clock.now(), action = "Spending account changed"))
        }
        initializeLocked()
    }

    suspend fun saveAccount(id: Long?, name: String) = db.withTransaction {
        require(name.isNotBlank() && name.length <= 80)
        if (id == null) dao.insertAccount(Account(bank = "Manual", kind = "Account", suffix = "", name = name.trim()))
        else {
            val account = requireNotNull(dao.account(id))
            dao.updateAccount(account.copy(name = name.trim()))
        }
    }

    suspend fun updateBudget(month: YearMonth, amount: Long, recurring: Boolean) = db.withTransaction {
        val todayMonth = YearMonth.from(today())
        require(amount >= 0 && month <= todayMonth && (!recurring || month == todayMonth))
        initializeLocked()
        val key = month.toString()
        val config = dao.configuration() ?: Configuration()
        val previous = dao.period(key)
        val account = previous?.accountId ?: requireNotNull(config.accountId) { "Select a spending account first" }
        dao.putPeriod(BudgetPeriod(key, account, amount))
        dao.budgetRevision(BudgetRevision(month = key, accountId = account, previousAccountId = previous?.accountId,
            oldAmount = previous?.amount, amount = amount, at = clock.now(),
            action = if (recurring) "Current and future months" else "Monthly budget updated"))
        if (recurring) dao.configure(config.copy(recurring = amount, initializedThrough = key))
    }

    suspend fun savePlannedBill(
        id: Long?, account: Long, name: String, amount: Long, matchDescription: String?, paymentId: Long? = null
    ) =
        db.withTransaction {
            require(dao.configuration()?.accountId == account)
            val title = name.trim()
            val description = matchDescription?.trim()?.takeIf { it.isNotEmpty() }
            require(title.length in 1..80 && amount > 0 && (description == null || description.length in 3..200))
            if (id == null) {
                if (paymentId != null) {
                    val today = today()
                    val entry = requireNotNull(dao.entry(paymentId))
                    require(entry.isCurrentBillDebit(account, today))
                    requireUnassignedBillPayment(paymentId, account, today)
                }
                val billId = dao.insertPlannedBill(PlannedBill(accountId = account, name = title, amount = amount,
                    matchDescription = description))
                if (paymentId != null) dao.linkPlannedBillPayment(PlannedBillPayment(paymentId, billId))
                billId
            } else {
                require(paymentId == null)
                val bill = requireNotNull(dao.plannedBill(id))
                require(bill.accountId == account)
                dao.updatePlannedBill(bill.copy(name = title, amount = amount, matchDescription = description))
                id
            }
        }

    suspend fun removePlannedBill(id: Long) = db.withTransaction {
        val bill = requireNotNull(dao.plannedBill(id))
        require(dao.configuration()?.accountId == bill.accountId)
        dao.deletePlannedBill(bill)
    }

    suspend fun assignPlannedBill(entryId: Long, billId: Long?, onlyUnassigned: Boolean = false) = db.withTransaction {
        val entry = requireNotNull(dao.entry(entryId))
        val account = requireNotNull(dao.configuration()?.accountId)
        val today = today()
        require(entry.isCurrentBillDebit(account, today))
        if (billId == null) dao.unlinkPlannedBillPayment(entryId)
        else {
            require(dao.plannedBill(billId)?.accountId == account)
            if (onlyUnassigned) requireUnassignedBillPayment(entryId, account, today)
            dao.linkPlannedBillPayment(PlannedBillPayment(entryId, billId))
        }
    }

    private suspend fun requireUnassignedBillPayment(entryId: Long, account: Long, today: LocalDate) {
        val bills = dao.plannedBills(account)
        if (bills.isEmpty()) return
        val first = YearMonth.from(today).atDay(1).toEpochDay()
        val last = today.toEpochDay()
        val prior = billReservations(bills, dao.budgetEntries(account, first, last),
            dao.plannedBillPayments(account, first, last))
        check(prior.statuses.none { it.includesPayment(entryId) }) {
            "This transaction changed. Reopen it before editing."
        }
    }

    suspend fun dashboard(): Dashboard {
        initializePeriods()
        return db.withTransaction {
            val today = today()
            val config = dao.configuration() ?: Configuration()
            val month = YearMonth.from(today)
            val period = dao.period(month.toString())
            val first = month.atDay(1).toEpochDay()
            val last = today.toEpochDay()
            val account = period?.accountId ?: config.accountId
            val bills = account?.let { dao.plannedBills(it) }.orEmpty()
            val entries = if (account != null && (period != null || bills.isNotEmpty())) {
                dao.budgetEntries(account, first, last)
            } else emptyList()
            val links = if (account != null && bills.isNotEmpty()) dao.plannedBillPayments(account, first, last) else emptyList()
            val reservations = billReservations(bills, entries, links)
            val allowance = period?.let {
                BudgetEngine.calculate(it.amount, config.recurring, today, dailyTotals(entries), reservations.budget)
            }
            Dashboard(today, config, period, allowance, dao.recent(), dao.reviewCount(), reservations.statuses)
        }
    }

    fun observeFinancialChanges() = db.invalidationTracker.createFlow(
        "configuration", "periods", "entries", "review", "planned_bills", "planned_bill_payments"
    )

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun observeDashboard() = observeFinancialChanges().mapLatest { dashboard() }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun observeAnalytics(account: Long) = db.invalidationTracker
        .createFlow("entries", "periods").mapLatest {
            db.withTransaction { dailyTotals(dao.analyticsEntries(account, today().toEpochDay())) }
        }

    fun search(filter: EntryFilter): kotlinx.coroutines.flow.Flow<List<Entry>> {
        val clauses = mutableListOf(if (filter.deleted) "e.deletedAt IS NOT NULL" else "e.deletedAt IS NULL")
        val args = mutableListOf<Any>()
        fun add(clause: String, value: Any) { clauses += clause; args += value }
        filter.from?.let { add("e.day >= ?", it.toEpochDay()) }
        filter.until?.let { add("e.day <= ?", it.toEpochDay()) }
        filter.account?.let { add("e.accountId = ?", it) }
        filter.direction?.let { add("e.direction = ?", it.name) }
        filter.minimum?.let { add("e.amount >= ?", it) }
        filter.maximum?.let { add("e.amount <= ?", it) }
        filter.included?.let { add("e.included = ?", if (it) 1 else 0) }
        if (filter.edited) clauses += "e.edited = 1"
        if (filter.manual) clauses += "e.smsId IS NULL"
        val text = filter.text.trim()
        if (text.isNotEmpty()) {
            val fields = listOf("s.body", "a.name", "a.suffix", "e.description", "e.reference", "e.category")
            val tests = fields.joinToString(" OR ") { "instr(lower(coalesce($it, '')), lower(?)) > 0" }
            repeat(fields.size) { args += text }
            val amount = Money.parse(text.removePrefix("₹").trim())
            val numeric = if (amount != null) {
                args += amount
                " OR e.amount = ?"
            } else ""
            clauses += "(${tests}$numeric)"
        }
        args += filter.limit
        return dao.search(SimpleSQLiteQuery(
            "SELECT e.* FROM entries e JOIN accounts a ON a.id = e.accountId LEFT JOIN sms s ON s.id = e.smsId " +
                "WHERE ${clauses.joinToString(" AND ")} ORDER BY e.day DESC, e.id DESC LIMIT ?", args.toTypedArray()
        ))
    }

    suspend fun saveEntry(draft: EntryDraft, id: Long? = null, reviewId: Long? = null, expectedModified: Long? = null) =
        db.withTransaction {
            require(draft.amount > 0 && draft.day <= today() && draft.description.length <= 500)
            requireNotNull(dao.account(draft.accountId))
            val now = clock.now()
            val day = draft.day.toEpochDay()
            if (id == null) {
                val review = reviewId?.let { requireNotNull(dao.review(it)) }
                if (review != null && review.status != "OPEN") return@withTransaction
                val sms = reviewId?.let { requireNotNull(dao.sms(it)) }
                dao.insertEntry(Entry(accountId = draft.accountId, smsId = reviewId, amount = draft.amount,
                    direction = draft.direction, day = day, occurredAt = null, receivedAt = sms?.receivedAt,
                    description = draft.description.trim(), method = null, reference = null, balance = null,
                    category = draft.category, edited = reviewId != null, createdAt = now, modifiedAt = now,
                    parserVersion = review?.parserVersion))
                review?.let { dao.putReview(it.copy(status = "RESOLVED")) }
            } else {
                val old = requireNotNull(dao.entry(id))
                check(old.deletedAt == null && (expectedModified == null || old.modifiedAt == expectedModified)) {
                    "This transaction changed. Reopen it before editing."
                }
                change(old, old.copy(accountId = draft.accountId, amount = draft.amount,
                    direction = draft.direction, day = day, occurredAt = old.occurredAt.takeIf { old.day == day },
                    description = draft.description.trim(), category = draft.category, edited = true), "Edited")
            }
        }

    suspend fun setDeleted(ids: Set<Long>, deleted: Boolean) = db.withTransaction {
        ids.forEach { id ->
            dao.entry(id)?.takeIf { (it.deletedAt != null) != deleted }?.let {
                change(it, it.copy(deletedAt = if (deleted) clock.now() else null), if (deleted) "Deleted" else "Restored")
            }
        }
    }

    suspend fun setIncluded(ids: Set<Long>, included: Boolean) = db.withTransaction {
        ids.forEach { id ->
            dao.entry(id)?.takeIf { it.deletedAt == null && it.included != included }?.let {
                change(it, it.copy(included = included), if (included) "Included" else "Excluded")
            }
        }
    }

    suspend fun purge(id: Long) = db.withTransaction {
        val entry = dao.entry(id)?.takeIf { it.deletedAt != null } ?: return@withTransaction
        dao.deleteEntry(id)
        entry.smsId?.let { smsId ->
            dao.sms(smsId)?.let { sms ->
                dao.tombstone(Tombstone(sms.fingerprint))
                val parsed = bankParser.parse(BankSms(
                    sms.providerId, sms.sender, sms.body, sms.receivedAt, sms.sentAt))
                if (parsed is ParseResult.Payment) {
                    paymentFingerprint(bankParser.bank, parsed.value)?.let {
                        dao.tombstone(Tombstone(it))
                    }
                }
            }
            dao.deleteSms(smsId)
        }
    }

    suspend fun ignoreReview(id: Long, purge: Boolean) = db.withTransaction {
        val review = dao.review(id)?.takeIf { it.status == "OPEN" } ?: return@withTransaction
        if (purge) {
            dao.sms(id)?.let { dao.tombstone(Tombstone(it.fingerprint)) }
            dao.deleteSms(id)
        } else dao.putReview(review.copy(status = "IGNORED"))
    }

    suspend fun resetEntry(id: Long) = db.withTransaction {
        val entry = dao.entry(id)?.takeIf { it.edited && it.deletedAt == null } ?: return@withTransaction
        val sms = entry.smsId?.let { dao.sms(it) } ?: return@withTransaction
        require(entry.parserVersion == bankParser.version) { "The parser version changed. Review the original SMS first." }
        val result = bankParser.parse(BankSms(sms.providerId, sms.sender, sms.body, sms.receivedAt, sms.sentAt))
        val payment = (result as? ParseResult.Payment)?.value
            ?: error("The original message needs manual review.")
        val account = dao.candidates(bankParser.bank, payment.account.kind, payment.account.suffix).singleOrNull()
            ?: error("The original account is ambiguous.")
        change(entry, entry.copy(accountId = account.id, amount = payment.amount, direction = payment.direction,
            day = payment.day.toEpochDay(), occurredAt = payment.occurredAt, description = payment.description,
            category = null, reference = payment.reference, balance = payment.balance, method = payment.method, edited = false),
            "Reset to parsed values")
    }

    private suspend fun change(old: Entry, new: Entry, action: String) {
        val at = maxOf(clock.now(), Math.addExact(old.modifiedAt, 1))
        val snapshot = JSONObject().put("amount", old.amount).put("direction", old.direction.name)
            .put("accountId", old.accountId).put("day", old.day).put("description", old.description)
            .put("category", old.category ?: JSONObject.NULL).put("included", old.included)
            .put("deletedAt", old.deletedAt ?: JSONObject.NULL).put("edited", old.edited)
        dao.revise(EntryRevision(entryId = old.id, changedAt = at, action = action, beforeJson = snapshot.toString()))
        dao.updateEntry(new.copy(modifiedAt = at))
    }
}

fun dailyTotals(entries: List<Entry>): List<DailyTotals> = entries.groupBy(Entry::day).map { (day, rows) ->
    var debits = BigInteger.ZERO
    var credits = BigInteger.ZERO
    for (entry in rows) {
        if (entry.direction == Direction.DEBIT) debits += entry.amount.toBigInteger()
        else credits += entry.amount.toBigInteger()
    }
    DailyTotals(LocalDate.ofEpochDay(day), debits, credits, rows.size)
}

