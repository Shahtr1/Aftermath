package com.example.aftermath.domain

import java.math.BigInteger
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

data class MonthRecord(val month: YearMonth, val debits: BigInteger, val credits: BigInteger, val count: Int) {
    val net: BigInteger get() = debits - credits
}
data class Forecast(val debits: BigInteger, val remaining: BigInteger, val exhausted: LocalDate?)
data class InsightSummary(
    val months: List<MonthRecord>, val averageObservedDay: BigInteger?,
    val highest: DailyTotals?, val lowest: DailyTotals?, val weekday: Map<DayOfWeek, BigInteger>,
    val forecast: Forecast?, val unusual: List<DailyTotals>,
    val estimatedBudget: BigInteger?, val projectedDebits: Map<Int, BigInteger>,
    val averageObservedMonth: BigInteger?
)

data class ObservedCharge(val description: String, val day: Long, val amount: Long)
data class RecurringCharge(val description: String, val amount: Long, val lastObserved: LocalDate, val observations: Int)

object Insights {
    fun recurringCharges(charges: List<ObservedCharge>): List<RecurringCharge> {
        val groups = charges.groupBy {
            it.description.trim().replace(Regex("\\s+"), " ").lowercase(java.util.Locale.ROOT) to it.amount
        }
        return groups.values.mapNotNull { matches ->
            val monthly = matches.groupBy { YearMonth.from(LocalDate.ofEpochDay(it.day)) }
            var best = emptyList<ObservedCharge>()
            val current = mutableListOf<ObservedCharge>()
            for (rows in monthly.toSortedMap().values) {
                val charge = rows.singleOrNull()
                val last = current.lastOrNull()
                val consecutive = charge != null && last != null &&
                    charge.day - last.day in 24..38 &&
                    YearMonth.from(LocalDate.ofEpochDay(last.day)).plusMonths(1) ==
                    YearMonth.from(LocalDate.ofEpochDay(charge.day))
                if (!consecutive) current.clear()
                if (charge != null) current.add(charge)
                if (current.size >= 3 && current.size >= best.size) best = current.toList()
            }
            best.lastOrNull()?.let { RecurringCharge(it.description, it.amount, LocalDate.ofEpochDay(it.day), best.size) }
        }.sortedByDescending { it.lastObserved }.take(12)
    }

    fun summarize(days: List<DailyTotals>, today: LocalDate, allowance: Allowance?): InsightSummary {
        val grouped = days.groupBy { YearMonth.from(it.day) }
        val months = grouped.map { (month, totals) ->
            MonthRecord(month, sum(totals.map { it.debits }), sum(totals.map { it.credits }), totals.sumOf { it.count })
        }.sortedByDescending { it.month }
        val spending = days.filter { it.debits.signum() > 0 }
        val average = days.takeIf { it.isNotEmpty() }?.let { sum(it.map { day -> day.debits }) / it.size.toBigInteger() }
        val weekday = days.groupBy { it.day.dayOfWeek }
            .mapValues { (_, totals) -> sum(totals.map { it.debits }) / totals.size.toBigInteger() }
        val sorted = spending.map { it.debits }.sorted()
        val unusual = if (sorted.size < 7) emptyList() else {
            val median = sorted[sorted.size / 2]
            val threshold = median * 3.toBigInteger()
            spending.filter { it.debits > threshold }.sortedByDescending { it.debits }.take(5)
        }
        val current = grouped[YearMonth.from(today)].orEmpty()
        val forecast = if (allowance != null && today.dayOfMonth >= 7 && current.size >= 3 &&
            current.minOf { it.day }.dayOfMonth <= 3) {
            val elapsed = today.dayOfMonth.toBigInteger()
            val future = (allowance.debits * (allowance.daysLeft - 1).toBigInteger()) / elapsed
            val until = if (allowance.remaining.signum() <= 0) today else if (allowance.debits.signum() > 0) {
                val (full, remainder) = (allowance.remaining * elapsed).divideAndRemainder(allowance.debits)
                val crossing = full + if (remainder.signum() > 0) BigInteger.ONE else BigInteger.ZERO
                if (crossing < allowance.daysLeft.toBigInteger()) today.plusDays(crossing.toLong()) else null
            } else null
            Forecast(allowance.debits + future, allowance.remaining - future, until)
        } else null
        // Require observations near both edges of a contiguous run before projecting long-term debits.
        val observedMonths = months.associateBy { it.month }
        val recent = buildList {
            var month = YearMonth.from(today).minusMonths(1)
            repeat(12) {
                val observed = grouped[month] ?: return@buildList
                if (observed.size < 7 || observed.minOf { it.day.dayOfMonth } > 3 ||
                    observed.maxOf { it.day.dayOfMonth } < month.lengthOfMonth() - 2) return@buildList
                add(requireNotNull(observedMonths[month]).debits)
                month = month.minusMonths(1)
            }
        }
        val monthlyAverage = months.takeIf { it.isNotEmpty() }?.let {
            sum(it.map(MonthRecord::debits)) / it.size.toBigInteger()
        }
        val recommendation = recent.takeIf { it.size >= 3 }?.sorted()?.let {
            if (it.size % 2 == 0) (it[it.size / 2 - 1] + it[it.size / 2]) / 2.toBigInteger()
            else it[it.size / 2]
        }
        val projection = listOf(3, 6, 12).filter { it <= recent.size }.associateWith { sum(recent.take(it)) }
        return InsightSummary(months, average, spending.maxByOrNull { it.debits },
            spending.minByOrNull { it.debits }, weekday, forecast, unusual, recommendation, projection, monthlyAverage)
    }

    private fun sum(values: List<BigInteger>) = values.fold(BigInteger.ZERO, BigInteger::add)
}
