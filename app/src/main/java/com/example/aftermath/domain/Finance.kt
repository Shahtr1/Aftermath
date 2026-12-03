package com.example.aftermath.domain

import java.math.BigInteger
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

val financialZone: ZoneId = ZoneId.of("Asia/Kolkata")

enum class Direction { DEBIT, CREDIT }

object Money {
    private val pattern = Regex("""(?:\d+|\d{1,3}(?:,\d{3})+|\d{1,2}(?:,\d{2})+,\d{3})(?:\.\d{1,2})?""")

    fun parse(text: String): Long? {
        val value = text.trim()
        if (!pattern.matches(value)) return null
        return try {
            value.replace(",", "").toBigDecimal().movePointRight(2).longValueExact()
        } catch (_: ArithmeticException) {
            null
        }
    }

    fun display(paise: Long): String {
        val format = DecimalFormat("'₹'#,##0.00;−'₹'#,##0.00", DecimalFormatSymbols(Locale.ENGLISH))
        return format.format(java.math.BigDecimal(paise.toBigInteger(), 2))
    }

    fun display(paise: BigInteger): String {
        val format = DecimalFormat("'₹'#,##0.00;−'₹'#,##0.00", DecimalFormatSymbols(Locale.ENGLISH))
        return format.format(java.math.BigDecimal(paise, 2))
    }
}

data class DailyTotals(
    val day: LocalDate,
    val debits: BigInteger,
    val credits: BigInteger,
    val count: Int
) {
    val net: BigInteger get() = debits - credits
}

data class Allowance(
    val remaining: BigInteger,
    val allocatedToday: BigInteger,
    val remainingToday: BigInteger,
    val availableToday: BigInteger,
    val tomorrow: BigInteger?,
    val tomorrowBeforeClamp: BigInteger?,
    val debits: BigInteger,
    val credits: BigInteger,
    val todayDebits: BigInteger,
    val daysLeft: Int
)

enum class DailyAllowanceWarning { LOW, EXHAUSTED }

data class DailyAllowanceIndicator(val filledDots: Int, val warning: DailyAllowanceWarning?) {
    companion object {
        const val DOT_COUNT = 49
    }
}

enum class BudgetPace { ON_TRACK, CAUTION, EXHAUSTED, OVERSPENDING }

data class BudgetHealth(
    val pace: BudgetPace,
    val elapsedPercent: Int,
    val consumedPercent: BigInteger,
    val marker: Int
)

object BudgetEngine {
    fun dailyAllowanceIndicator(allowance: Allowance?): DailyAllowanceIndicator {
        if (allowance == null) return DailyAllowanceIndicator(0, null)
        val allocated = allowance.allocatedToday.max(BigInteger.ZERO)
        val available = allowance.availableToday.max(BigInteger.ZERO).min(allocated)
        if (available.signum() == 0) return DailyAllowanceIndicator(0, DailyAllowanceWarning.EXHAUSTED)
        val warning = DailyAllowanceWarning.LOW.takeIf { available * BigInteger.TEN <= allocated }
        val dots = ((available * DailyAllowanceIndicator.DOT_COUNT.toBigInteger() + allocated - BigInteger.ONE) / allocated).toInt()
        return DailyAllowanceIndicator(dots, warning)
    }

    fun health(budget: Long?, allowance: Allowance?, today: LocalDate): BudgetHealth? {
        if (budget == null || budget <= 0 || allowance == null) return null
        val starting = budget.toBigInteger()
        val used = (starting - allowance.remaining).max(BigInteger.ZERO)
        val days = today.lengthOfMonth().toBigInteger()
        val elapsed = today.dayOfMonth.toBigInteger()
        val planned = starting * elapsed
        val actual = used * days
        val full = starting * days
        val pace = when {
            allowance.remaining.signum() < 0 -> BudgetPace.OVERSPENDING
            allowance.remaining.signum() == 0 -> BudgetPace.EXHAUSTED
            actual <= planned -> BudgetPace.ON_TRACK
            else -> BudgetPace.CAUTION
        }
        val marker = when (pace) {
            BudgetPace.ON_TRACK -> (actual * 40.toBigInteger() / planned).toInt()
            BudgetPace.CAUTION -> 40 + ((actual - planned) * 30.toBigInteger() / (full - planned)).toInt()
            BudgetPace.EXHAUSTED -> 70
            BudgetPace.OVERSPENDING -> 70 + ((actual - full) * 30.toBigInteger() / full).min(30.toBigInteger()).toInt()
        }
        return BudgetHealth(pace, today.dayOfMonth * 100 / today.lengthOfMonth(),
            used * 100.toBigInteger() / starting, marker)
    }

    fun calculate(
        budget: Long, nextRecurring: Long?, today: LocalDate, days: Iterable<DailyTotals>
    ): Allowance {
        require(budget >= 0 && (nextRecurring == null || nextRecurring >= 0))
        val month = YearMonth.from(today)
        val daysLeft = today.lengthOfMonth() - today.dayOfMonth + 1
        var debits = BigInteger.ZERO
        var credits = BigInteger.ZERO
        var todayDebits = BigInteger.ZERO
        for (day in days) {
            if (YearMonth.from(day.day) != month || day.day > today) continue
            require(day.debits.signum() >= 0 && day.credits.signum() >= 0)
            debits += day.debits
            credits += day.credits
            if (day.day == today) todayDebits += day.debits
        }
        val remaining = budget.toBigInteger() + credits - debits
        val allocated = floorDivide(remaining + todayDebits, daysLeft)
        val todayRemaining = allocated - todayDebits
        val tomorrow = if (daysLeft == 1) {
            nextRecurring?.let { floorDivide(it.toBigInteger(), month.plusMonths(1).lengthOfMonth()) }
        } else floorDivide(remaining, daysLeft - 1)
        return Allowance(
            remaining, allocated, todayRemaining, remaining.min(todayRemaining).max(BigInteger.ZERO),
            tomorrow?.max(BigInteger.ZERO), tomorrow, debits, credits, todayDebits, daysLeft
        )
    }

    private fun floorDivide(value: BigInteger, divisor: Int): BigInteger {
        val (quotient, remainder) = value.divideAndRemainder(divisor.toBigInteger())
        return if (remainder.signum() < 0) quotient - BigInteger.ONE else quotient
    }
}

class FinancialClock(private val clock: Clock) {
    fun now(): Long = clock.millis()
    fun today(): LocalDate = LocalDate.now(clock.withZone(financialZone))
}
