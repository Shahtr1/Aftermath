package com.example.aftermath.domain

import java.math.BigInteger
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

data class MonthRecord(val month: YearMonth, val debits: BigInteger, val credits: BigInteger, val count: Int) {
    val net: BigInteger get() = debits - credits
}
data class InsightSummary(
    val months: List<MonthRecord>, val averageObservedDay: BigInteger?,
    val highest: DailyTotals?, val lowest: DailyTotals?, val weekday: Map<DayOfWeek, BigInteger>,
    val unusual: List<DailyTotals>,
    val estimatedBudget: BigInteger?, val projectedDebits: Map<Int, BigInteger>,
    val averageObservedMonth: BigInteger?, val monthChangePercent: BigInteger?,
    val completedMonthsWithCoverage: List<MonthRecord>, val sixMonthBudgetBalance: BigInteger?
)

data class ObservedCharge(val description: String, val day: Long, val amount: Long)
data class RecurringCharge(val description: String, val amount: Long, val lastObserved: LocalDate, val observations: Int)

object Insights {
    fun recurringCharges(charges: List<ObservedCharge>): List<RecurringCharge> {
        val groups = charges.filter { billPaymentDescription(it.description) != null }.groupBy {
            billMatchDescription(it.description) to it.amount
        }
        return groups.values.mapNotNull { matches ->
            val monthly = matches.groupBy { YearMonth.from(LocalDate.ofEpochDay(it.day)) }
            var latest: RecurringCharge? = null
            val current = mutableListOf<ObservedCharge>()
            for (rows in monthly.toSortedMap().values) {
                val charge = rows.singleOrNull()
                val last = current.lastOrNull()
                val consecutive = charge != null && last != null &&
                    charge.day - last.day in 24..38 &&
                    YearMonth.from(LocalDate.ofEpochDay(last.day)).plusMonths(1) ==
                    YearMonth.from(LocalDate.ofEpochDay(charge.day))
                if (!consecutive) current.clear()
                if (charge != null) {
                    current.add(charge)
                    if (current.size >= 3) {
                        latest = RecurringCharge(charge.description, charge.amount,
                            LocalDate.ofEpochDay(charge.day), current.size)
                    }
                }
            }
            latest
        }.sortedByDescending { it.lastObserved }
    }

    fun recentRecurringTotal(charges: List<RecurringCharge>, today: LocalDate): BigInteger? {
        val start = YearMonth.from(today).minusMonths(1).atDay(1)
        val recent = charges.filter { it.lastObserved in start..today }
        return recent.takeIf { it.isNotEmpty() }?.fold(BigInteger.ZERO) { total, charge -> total + charge.amount.toBigInteger() }
    }

    fun summarize(
        days: List<DailyTotals>, today: LocalDate, allowance: Allowance?, recurringBudget: Long? = null
    ): InsightSummary {
        val grouped = days.groupBy { YearMonth.from(it.day) }
        val months = grouped.map { (month, totals) ->
            MonthRecord(month, sum(totals.map { it.debits }), sum(totals.map { it.credits }), totals.sumOf { it.count })
        }.sortedByDescending { it.month }
        val spending = days.filter { it.debits.signum() > 0 }
        val average = days.takeIf { it.isNotEmpty() }?.let { sum(it.map { day -> day.debits }) / it.size.toBigInteger() }
        val weekday = days.groupBy { it.day.dayOfWeek }
            .mapValues { (_, totals) -> sum(totals.map { it.debits }) / totals.size.toBigInteger() }
        val everydaySpending = spending.map { day ->
            day.copy(debits = day.debits - (allowance?.bills?.coveredByDay?.get(day.day) ?: BigInteger.ZERO))
        }.filter { it.debits.signum() > 0 }
        val sorted = everydaySpending.map { it.debits }.sorted()
        val unusual = if (sorted.size < 7) emptyList() else {
            val median = sorted[sorted.size / 2]
            val threshold = median * 3.toBigInteger()
            everydaySpending.filter { it.debits > threshold }.sortedByDescending { it.debits }.take(5)
        }
        // Require observations near both edges of a contiguous run before projecting long-term debits.
        val observedMonths = months.associateBy { it.month }
        val recent = buildList {
            var month = YearMonth.from(today).minusMonths(1)
            repeat(12) {
                val observed = grouped[month] ?: return@buildList
                if (observed.size < 7 || observed.minOf { it.day.dayOfMonth } > 3 ||
                    observed.maxOf { it.day.dayOfMonth } < month.lengthOfMonth() - 2) return@buildList
                add(requireNotNull(observedMonths[month]))
                month = month.minusMonths(1)
            }
        }
        val monthlyAverage = months.takeIf { it.isNotEmpty() }?.let {
            sum(it.map(MonthRecord::debits)) / it.size.toBigInteger()
        }
        val recentDebits = recent.map(MonthRecord::debits)
        val recommendation = recentDebits.takeIf { it.size >= 3 }?.sorted()?.let {
            if (it.size % 2 == 0) (it[it.size / 2 - 1] + it[it.size / 2]) / 2.toBigInteger()
            else it[it.size / 2]
        }
        val projection = listOf(3, 6, 12).filter { it <= recentDebits.size }
            .associateWith { sum(recentDebits.take(it)) }
        val monthChange = if (recentDebits.size >= 2) percentChange(recentDebits[0], recentDebits[1]) else null
        val sixMonthBalance = projection[6]?.let { projected ->
            recurringBudget?.let { it.toBigInteger() * 6.toBigInteger() - projected }
        }
        return InsightSummary(months, average, spending.maxByOrNull { it.debits },
            spending.minByOrNull { it.debits }, weekday, unusual, recommendation, projection, monthlyAverage,
            monthChange, recent, sixMonthBalance)
    }

    private fun percentChange(value: BigInteger, baseline: BigInteger): BigInteger? =
        if (baseline.signum() <= 0) null else (value - baseline) * 100.toBigInteger() / baseline

    private fun sum(values: List<BigInteger>) = values.fold(BigInteger.ZERO, BigInteger::add)
}
