package com.example.aftermath.data

import com.example.aftermath.core.database.Entry
import com.example.aftermath.core.database.PlannedBill
import com.example.aftermath.core.database.PlannedBillPayment
import com.example.aftermath.domain.BillBudget
import com.example.aftermath.domain.Direction
import com.example.aftermath.domain.billMatchDescription
import java.math.BigInteger
import java.time.LocalDate
import java.time.YearMonth

data class PlannedBillStatus(
    val bill: PlannedBill,
    val paid: BigInteger,
    val manualPaymentIds: Set<Long>,
    val automaticPaymentId: Long?
) {
    val reserved = (bill.amount.toBigInteger() - paid).max(BigInteger.ZERO)

    fun includesPayment(entryId: Long): Boolean = entryId == automaticPaymentId || entryId in manualPaymentIds
}

internal fun Entry.isCurrentBillDebit(account: Long?, today: LocalDate): Boolean {
    val date = LocalDate.ofEpochDay(day)
    return accountId == account && direction == Direction.DEBIT && included && deletedAt == null &&
        date <= today && YearMonth.from(date) == YearMonth.from(today)
}

internal data class BillReservations(val statuses: List<PlannedBillStatus>, val budget: BillBudget)

internal fun billReservations(
    bills: List<PlannedBill>, entries: List<Entry>, links: List<PlannedBillPayment>
): BillReservations {
    if (bills.isEmpty()) return BillReservations(emptyList(), BillBudget())
    val debitEntries = entries.filter { it.direction == Direction.DEBIT && it.included && it.deletedAt == null }
    val billsById = bills.associateBy { it.id }
    val linkedBillIds = links.associate { it.entryId to it.billId }
    val manualPayments = debitEntries.filter { entry ->
        billsById[linkedBillIds[entry.id]]?.accountId == entry.accountId
    }.groupBy { linkedBillIds.getValue(it.id) }
    val linkedIds = manualPayments.values.flatten().mapTo(mutableSetOf()) { it.id }
    val automaticRules = bills.mapNotNull { bill ->
        bill.matchDescription?.let { Triple(bill.accountId, billMatchDescription(it), bill.amount) to bill.id }
    }.groupBy({ it.first }, { it.second })
    val unlinkedByRule = if (automaticRules.isEmpty()) emptyMap() else debitEntries.filterNot { it.id in linkedIds }
        .groupBy { Triple(it.accountId, billMatchDescription(it.description), it.amount) }
    val coveredByDay = mutableMapOf<LocalDate, BigInteger>()
    val statuses = bills.map { bill ->
        val manual = manualPayments[bill.id].orEmpty()
        val key = bill.matchDescription?.let { Triple(bill.accountId, billMatchDescription(it), bill.amount) }
        val automatic = if (key != null && manual.isEmpty() && automaticRules[key]?.singleOrNull() == bill.id) {
            unlinkedByRule[key]?.singleOrNull()
        } else null
        val payments = manual + listOfNotNull(automatic)
        var pending = bill.amount.toBigInteger()
        var paid = BigInteger.ZERO
        for (entry in payments.sortedWith(compareBy(Entry::day, Entry::id))) {
            val amount = entry.amount.toBigInteger()
            val covered = minOf(pending, amount)
            val day = LocalDate.ofEpochDay(entry.day)
            coveredByDay[day] = (coveredByDay[day] ?: BigInteger.ZERO) + covered
            pending -= covered
            paid += amount
        }
        PlannedBillStatus(bill, paid, manual.mapTo(mutableSetOf()) { it.id }, automatic?.id)
    }
    val planned = bills.fold(BigInteger.ZERO) { total, bill -> total + bill.amount.toBigInteger() }
    return BillReservations(statuses, BillBudget(planned, coveredByDay))
}
