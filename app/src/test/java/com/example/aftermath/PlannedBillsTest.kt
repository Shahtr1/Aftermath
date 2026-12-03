package com.example.aftermath

import com.example.aftermath.domain.BillBudget
import com.example.aftermath.domain.BudgetEngine
import com.example.aftermath.domain.BudgetPace
import com.example.aftermath.domain.DailyTotals
import com.example.aftermath.domain.Insights
import java.math.BigInteger
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class PlannedBillsTest {
    private val april = LocalDate.of(2026, 4, 1)
    private fun total(day: Int, debit: Long, credit: Long = 0) =
        DailyTotals(april.withDayOfMonth(day), debit.toBigInteger(), credit.toBigInteger(), 1)

    @Test fun payingRentSpendsTheReserveWithoutChangingEverydayAllowanceOrPace() {
        val plan = 1_500_000.toBigInteger()
        val before = BudgetEngine.calculate(3_000_000, 3_000_000, april, emptyList(), BillBudget(plan))
        val rent = 1_200_000.toBigInteger()
        val after = BudgetEngine.calculate(3_000_000, 3_000_000, april, listOf(total(1, 1_200_000)),
            BillBudget(plan, mapOf(april to rent)))
        assertEquals(3_000_000.toBigInteger(), before.remaining)
        assertEquals(1_800_000.toBigInteger(), after.remaining)
        assertEquals(300_000.toBigInteger(), after.bills.reserved)
        assertEquals(plan, after.everydayRemaining)
        assertEquals(50_000.toBigInteger(), before.availableToday)
        assertEquals(before.availableToday, after.availableToday)
        assertEquals(before.tomorrow, after.tomorrow)
        assertEquals(BigInteger.ZERO, after.everydayDebitsToday)
        assertEquals(rent, after.todayDebits)
        assertEquals(BudgetPace.ON_TRACK, BudgetEngine.health(3_000_000, after, april)?.pace)
        assertNull(BudgetEngine.dailyAllowanceIndicator(after).warning)
    }

    @Test fun billsShortfallAndActualOverspendingHaveDistinctStatuses() {
        val plan = BillBudget(90_000.toBigInteger())
        fun health(debit: Long) = BudgetEngine.calculate(100_000, null, april, listOf(total(1, debit)), plan)
            .let { requireNotNull(BudgetEngine.health(100_000, it, april)) }
        assertEquals(BudgetPace.CAUTION, health(1_000).pace)
        assertEquals(BudgetPace.BILLS_UNFUNDED, health(15_000).pace)
        assertEquals(BudgetPace.EXHAUSTED, health(100_000).pace)
        assertEquals(BudgetPace.OVERSPENDING, health(100_001).pace)
        val fullyReserved = BudgetEngine.calculate(90_000, null, april, emptyList(), plan)
        assertNull(BudgetEngine.health(90_000, fullyReserved, april)?.consumedPercent)
        val credited = BudgetEngine.calculate(90_000, null, april, listOf(total(1, 0, 30_000)), plan)
        assertEquals(1_000.toBigInteger(), credited.availableToday)
    }

    @Test fun nextMonthEstimateUsesFullReserveEvenWhenCurrentBillsArePaid() {
        val plan = BillBudget(1_500_000.toBigInteger(), mapOf(april to 1_500_000.toBigInteger()))
        val allowance = BudgetEngine.calculate(3_000_000, 3_050_000, april.withDayOfMonth(30),
            listOf(total(1, 1_500_000)), plan)
        assertEquals(BigInteger.ZERO, allowance.bills.reserved)
        assertEquals(50_000.toBigInteger(), allowance.tomorrow)
    }

    @Test fun forecastCountsPaidAndUnpaidBillsOnceAndUnusualUsesEverydaySpending() {
        val today = april.withDayOfMonth(10)
        val days = listOf(total(1, 1_200_000)) + (2..10).map { total(it, 10_000) }
        val allowance = BudgetEngine.calculate(3_000_000, null, today, days,
            BillBudget(1_500_000.toBigInteger(), mapOf(april to 1_200_000.toBigInteger())))
        val summary = Insights.summarize(days, today, allowance)
        assertEquals(1_290_000.toBigInteger(), summary.months.single().debits)
        assertEquals(1_200_000.toBigInteger(), summary.highest?.debits)
        assertTrue(summary.unusual.isEmpty())
        assertEquals(1_770_000.toBigInteger(), summary.forecast?.debits)
        assertEquals(1_230_000.toBigInteger(), summary.forecast?.remaining)
        assertNull(summary.forecast?.exhausted)
    }
}
