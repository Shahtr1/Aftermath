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

object BudgetEngine {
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
