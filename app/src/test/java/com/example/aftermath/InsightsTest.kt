package com.example.aftermath

import com.example.aftermath.domain.*
import java.math.BigInteger
import java.time.LocalDate
import java.time.YearMonth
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
            val dates = listOf(1, 5, 9, 14, 18, 22, YearMonth.of(2026, month).lengthOfMonth())
            dates.map { date ->
                val debit = if (month == 5) 2_000 else 1_000
                DailyTotals(LocalDate.of(2026, month, date), debit.toBigInteger(), BigInteger.ZERO, 1)
            }
        }
        val today = LocalDate.of(2026, 7, 2)
        val summary = Insights.summarize(observations, today, null, recurringBudget = 10_000)
        assertEquals((-50).toBigInteger(), summary.monthChangePercent)
        assertEquals(7_000.toBigInteger(), summary.estimatedBudget)
        assertEquals(49_000.toBigInteger(), summary.projectedDebits[6])
        assertEquals(11_000.toBigInteger(), summary.sixMonthBudgetBalance)
        assertNull(Insights.summarize(observations, today, null).sixMonthBudgetBalance)
        assertNull(Insights.summarize(observations.dropLast(7), today, null, recurringBudget = 10_000).monthChangePercent)
    }

    @Test fun aMonthWithZeroRecordedDebitsCanBeComparedWithoutAPercent() {
        val months = listOf(YearMonth.of(2026, 5), YearMonth.of(2026, 6))
        val observations = months.flatMap { month ->
            listOf(1, 5, 9, 14, 18, 22, month.lengthOfMonth()).map { date ->
                val debit = if (month == months.last()) 1_000.toBigInteger() else BigInteger.ZERO
                DailyTotals(month.atDay(date), debit, 2_000.toBigInteger(), 1)
            }
        }
        val summary = Insights.summarize(observations, LocalDate.of(2026, 7, 2), null)
        assertNull(summary.monthChangePercent)
        assertEquals(months.reversed(), summary.completedMonthsWithCoverage.map { it.month })
        assertEquals(listOf(7_000.toBigInteger(), BigInteger.ZERO), summary.completedMonthsWithCoverage.map { it.debits })
    }

    @Test fun recentRecurringTotalUsesTheLatestQualifyingPatternAfterAGap() {
        val observations = listOf(1, 2, 3, 4, 7, 8, 9).map { month ->
            ObservedCharge("Example subscription", LocalDate.of(2026, month, 10).toEpochDay(), 9_999)
        }
        val charges = Insights.recurringCharges(observations)
        assertEquals(LocalDate.of(2026, 9, 10), charges.single().lastObserved)
        assertEquals(9_999.toBigInteger(), Insights.recentRecurringTotal(charges, LocalDate.of(2026, 10, 1)))
        assertNull(Insights.recentRecurringTotal(charges, LocalDate.of(2026, 11, 1)))
    }

    @Test fun monthlyNetSpendingSubtractsRecordedCredits() {
        val today = LocalDate.of(2026, 4, 10)
        val observations = listOf(day(1, 25_000), day(5, 25_000, 20_000), day(10, 50_000))
        val allowance = BudgetEngine.calculate(225_000, 225_000, today, observations)
        val summary = Insights.summarize(observations, today, allowance)
        assertEquals(BigInteger.valueOf(80_000), summary.months.single().net)
        assertNull(Insights.summarize(emptyList(), today, allowance).averageObservedDay)
    }
}
