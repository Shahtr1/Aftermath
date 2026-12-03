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
