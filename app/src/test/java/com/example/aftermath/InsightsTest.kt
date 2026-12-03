package com.example.aftermath

import com.example.aftermath.domain.*
import java.math.BigInteger
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class InsightsTest {
    private fun day(number: Int, debit: Long, credit: Long = 0) =
        DailyTotals(LocalDate.of(2026, 4, number), debit.toBigInteger(), credit.toBigInteger(), 1)

    @Test fun recurringDebitsRequireThreeConsecutiveMonthlyOccurrences() {
        fun charge(name: String, date: String, amount: Long = 9_999) =
            ObservedCharge(name, LocalDate.parse(date).toEpochDay(), amount)
        val observations = listOf(
            charge("Example subscription", "2026-01-30"), charge("example  subscription", "2026-02-28"),
            charge("Example subscription", "2026-03-30"), charge("Example subscription", "2026-04-30", 10_000),
            charge("Regular merchant", "2026-01-04"), charge("Regular merchant", "2026-02-04"),
            charge("Regular merchant", "2026-02-21"), charge("Regular merchant", "2026-03-04")
        )
        val recurring = Insights.recurringCharges(observations).single()
        assertEquals(9_999L, recurring.amount)
        assertEquals(3, recurring.observations)
        assertEquals(LocalDate.parse("2026-03-30"), recurring.lastObserved)
    }

    @Test fun repeatedBankSupportFootersDoNotBecomeBillSuggestions() {
        val observations = (1..3).flatMap { month ->
            val day = LocalDate.of(2026, month, 10).toEpochDay()
            listOf(ObservedCharge("dispute call 1800123456 or SMS BLOCK 001", day, 20_000),
                ObservedCharge("Call 1800123456 for support", day, 30_000),
                ObservedCharge("Example Internet", day, 50_000))
        }
        assertEquals(listOf("Example Internet"), Insights.recurringCharges(observations).map { it.description })
    }

    @Test fun overviewUsesCompletedMonthsAndRecurringBudget() {
        val observations = (1..6).flatMap { month ->
            val dates = listOf(1, 5, 9, 14, 18, 22, java.time.YearMonth.of(2026, month).lengthOfMonth())
            dates.map { date ->
                val debit = if (month == 5) 2_000 else 1_000
                DailyTotals(LocalDate.of(2026, month, date), debit.toBigInteger(), BigInteger.ZERO, 1)
            }
        }
        val today = LocalDate.of(2026, 7, 2)
        val summary = Insights.summarize(observations, today, null, recurringBudget = 10_000)
        assertEquals((-50).toBigInteger(), summary.monthChangePercent)
        assertEquals(49_000.toBigInteger(), summary.projectedDebits[6])
        assertEquals(11_000.toBigInteger(), summary.sixMonthBudgetBalance)
        assertNull(Insights.summarize(observations, today, null).sixMonthBudgetBalance)
        assertNull(Insights.summarize(observations.dropLast(7), today, null, recurringBudget = 10_000).monthChangePercent)
    }

    @Test fun weekendComparisonUsesAveragePerObservedDay() {
        val monday = LocalDate.parse("2026-06-01")
        val observations = (0L..6).map { offset ->
            val debit = if (offset >= 5) 1_500 else 1_000
            DailyTotals(monday.plusDays(offset), debit.toBigInteger(), BigInteger.ZERO, 1)
        }
        val today = monday.plusDays(6)
        assertEquals(50.toBigInteger(), Insights.summarize(observations, today, null).weekendChangePercent)
        assertNull(Insights.summarize(observations.dropLast(1), today, null).weekendChangePercent)
    }

    @Test fun forecastingRequiresEvidenceAndPreservesActualCredits() {
        val today = LocalDate.of(2026, 4, 10)
        val observations = listOf(day(1, 25_000), day(5, 25_000, 20_000), day(10, 50_000))
        val allowance = BudgetEngine.calculate(225_000, 225_000, today, observations)
        val summary = Insights.summarize(observations, today, allowance)
        assertEquals(BigInteger.valueOf(300_000), summary.forecast?.debits)
        assertEquals(BigInteger.valueOf(-55_000), summary.forecast?.remaining)
        assertEquals(LocalDate.of(2026, 4, 25), summary.forecast?.exhausted)
        assertEquals(BigInteger.valueOf(80_000), summary.months.single().net)
        assertNull(Insights.summarize(listOf(day(10, 100)), today, allowance).forecast)
        assertNull(Insights.summarize(emptyList(), today, allowance).averageObservedDay)
    }
}
