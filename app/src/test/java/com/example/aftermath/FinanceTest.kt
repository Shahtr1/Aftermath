package com.example.aftermath

import com.example.aftermath.domain.*
import java.math.BigInteger
import java.time.LocalDate
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class FinanceTest {
    private fun total(day: String, debit: Long = 0, credit: Long = 0) =
        DailyTotals(LocalDate.parse(day), debit.toBigInteger(), credit.toBigInteger(), 1)

    @Test fun dailyAllowanceWarningUsesExactPaiseAtTenPercent() {
        val today = LocalDate.parse("2026-04-01")
        fun indicator(spent: Long) = BudgetEngine.dailyAllowanceIndicator(
            BudgetEngine.calculate(300_000L, null, today, listOf(total(today.toString(), debit = spent)))
        )
        assertEquals(DailyAllowanceIndicator.DOT_COUNT, indicator(0).filledDots)
        assertNull(indicator(8_999).warning)
        assertEquals(DailyAllowanceWarning.LOW, indicator(9_000).warning)
        assertEquals(5, indicator(9_000).filledDots)
        assertEquals(DailyAllowanceWarning.LOW, indicator(9_999).warning)
        assertEquals(DailyAllowanceIndicator(0, DailyAllowanceWarning.EXHAUSTED), indicator(10_000))
        assertEquals(DailyAllowanceIndicator(0, DailyAllowanceWarning.EXHAUSTED), indicator(10_001))
        assertNull(BudgetEngine.dailyAllowanceIndicator(null).warning)
    }

    @Test fun budgetHealthComparesNetConsumptionToCalendarPace() {
        val date = LocalDate.of(2026, 4, 12)
        fun health(debits: Long, credits: Long = 0): BudgetHealth {
            val day = DailyTotals(date, debits.toBigInteger(), credits.toBigInteger(), 1)
            val allowance = BudgetEngine.calculate(100_000, 100_000, date, listOf(day))
            return requireNotNull(BudgetEngine.health(100_000, allowance, date))
        }
        val onTrack = health(42_000, 10_000)
        assertEquals(BudgetPace.ON_TRACK, onTrack.pace)
        assertEquals(40, onTrack.elapsedPercent)
        assertEquals(32.toBigInteger(), onTrack.consumedPercent)
        assertEquals(32, onTrack.marker)
        assertEquals(BudgetPace.CAUTION, health(75_000).pace)
        assertEquals(BudgetPace.EXHAUSTED, health(100_000).pace)
        assertEquals(BudgetPace.OVERSPENDING, health(125_000).pace)
        assertEquals(BigInteger.ZERO, health(0, 30_000).consumedPercent)
        assertNull(BudgetEngine.health(0, null, date))
    }

    @Test fun underspendingAndOverspendingChangeTomorrowAtPaisaPrecision() {
        val day1 = total("2026-04-01", debit = 50_000)
        val first = BudgetEngine.calculate(3_000_000, 3_000_000, day1.day, listOf(day1))
        assertEquals(50_000.toBigInteger(), first.availableToday)
        assertEquals(101_724.toBigInteger(), first.tomorrow)
        val day2 = total("2026-04-02", debit = 200_000)
        val second = BudgetEngine.calculate(3_000_000, 3_000_000, day2.day, listOf(day1, day2))
        assertEquals(BigInteger.ZERO, second.availableToday)
        assertEquals(98_214.toBigInteger(), second.tomorrow)
        assertEquals(2_750_000.toBigInteger(), second.remaining)
    }

    @Test fun creditsSpreadAcrossRemainingDaysAndDebitAppliesImmediately() {
        val row = total("2024-02-28", debit = 75, credit = 100)
        val allowance = BudgetEngine.calculate(100, 3_100, row.day, listOf(row))
        assertEquals(2, allowance.daysLeft)
        assertEquals(100.toBigInteger(), allowance.allocatedToday)
        assertEquals(25.toBigInteger(), allowance.availableToday)
        assertEquals(125.toBigInteger(), allowance.tomorrow)
    }

    @Test fun leapAndYearEndUseNextRecurringBudgetWithoutCarryForward() {
        for (date in listOf("2024-02-29", "2025-02-28", "2025-12-31")) {
            val row = total(date, debit = 30_000)
            val allowance = BudgetEngine.calculate(100, 31_000, row.day, listOf(row))
            assertEquals(1, allowance.daysLeft)
            assertEquals((-29_900).toBigInteger(), allowance.remaining)
            assertEquals(BigInteger.ZERO, allowance.availableToday)
            assertEquals(1_000.toBigInteger(), allowance.tomorrow)
        }
    }

    @Test fun deficitsRoundDownToWholePaiseAndSurviveClamp() {
        val spending = total("2026-04-29", debit = 101)
        val allowance = BudgetEngine.calculate(100, null, LocalDate.parse("2026-04-30"), listOf(spending))
        assertEquals((-1).toBigInteger(), allowance.allocatedToday)
        assertEquals(BigInteger.ZERO, allowance.availableToday)
        assertNull(allowance.tomorrow)
        val first = BudgetEngine.calculate(100, null, spending.day, listOf(spending))
        assertEquals((-1).toBigInteger(), first.tomorrowBeforeClamp)
    }

    @Test fun balancesStayExactAboveLongRange() {
        val row = total("2026-04-04", credit = Long.MAX_VALUE)
        val allowance = BudgetEngine.calculate(Long.MAX_VALUE, null, row.day, listOf(row))
        assertEquals(Long.MAX_VALUE.toBigInteger() * 2.toBigInteger(), allowance.remaining)
    }

    @Test fun financialClockUsesKolkataRegardlessOfOriginClockZone() {
        val clock = FinancialClock(Clock.fixed(Instant.parse("2026-12-31T18:35:00Z"), ZoneOffset.ofHours(-8)))
        assertEquals(LocalDate.parse("2027-01-01"), clock.today())
    }

    @Test fun randomizedFinancialInvariantsHoldAtFixedSeed() {
        val random = Random(217_982)
        repeat(500) {
            val today = LocalDate.of(2024, 2, random.nextInt(1, 30))
            val budget = random.nextLong(0, 900_000_000)
            val days = List(random.nextInt(50)) {
                val day = today.withDayOfMonth(random.nextInt(1, today.dayOfMonth + 1))
                DailyTotals(day, random.nextLong(2_000_000).toBigInteger(), random.nextLong(2_000_000).toBigInteger(), 1)
            }
            val financial = BudgetEngine.calculate(budget, budget, today, days)
            val independent = days.fold(budget.toBigInteger()) { balance, row -> balance + row.credits - row.debits }
            assertEquals(independent, financial.remaining)
            assertEquals(financial, BudgetEngine.calculate(budget, budget, today, days.shuffled(random)))
            assertTrue(financial.availableToday.signum() >= 0)
        }
    }

    @Test fun monetaryParsingRejectsMalformedPrecisionAndOverflow() {
        assertEquals(12_345_678L, Money.parse("1,23,456.78"))
        assertEquals(125_050L, Money.parse("1,250.50"))
        listOf("1.234", "12,3.00", "2.", "-2", "92233720368547758.08").forEach { assertNull(Money.parse(it)) }
        assertEquals(Long.MAX_VALUE, Money.parse("92233720368547758.07"))
    }
}
