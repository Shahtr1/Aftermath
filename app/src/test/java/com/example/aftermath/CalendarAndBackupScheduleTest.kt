package com.example.aftermath

import com.example.aftermath.data.backup.BackupCadence
import com.example.aftermath.domain.DailyTotals
import com.example.aftermath.domain.SpendingHeatMap
import java.math.BigInteger
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class CalendarAndBackupScheduleTest {
    @Test fun februaryAlignsToSundayAndUsesDebitsInTheSelectedMonth() {
        val february = YearMonth.of(2024, 2)
        val heat = SpendingHeatMap(february, listOf(
            DailyTotals(february.atDay(1), 25.toBigInteger(), BigInteger.ZERO, 1),
            DailyTotals(february.atDay(12), BigInteger.ZERO, 300.toBigInteger(), 1),
            DailyTotals(february.atEndOfMonth(), 100.toBigInteger(), 7.toBigInteger(), 2),
            DailyTotals(february.plusMonths(1).atDay(1), 999.toBigInteger(), BigInteger.ZERO, 1)
        ))
        assertEquals(5, heat.weeks)
        assertNull(heat.dayAt(0, 3))
        assertEquals(1, heat.dayAt(0, 4))
        assertEquals(29, heat.dayAt(4, 4))
        assertNull(heat.dayAt(4, 5))
        assertEquals(1, heat.intensity(1))
        assertEquals(0, heat.intensity(2))
        assertEquals(0, heat.intensity(12))
        assertEquals(SpendingHeatMap.MAX_INTENSITY, heat.intensity(29))
        assertEquals(125.toBigInteger(), heat.totalDebits)
    }

    @Test fun heatMapKeepsEqualDebitsTogetherWithinThreeSpendingLevels() {
        val month = YearMonth.of(2024, 2)
        val debits = listOf(100, 101, 100, 99, 100_000)
        val heat = SpendingHeatMap(month, debits.mapIndexed { index, spent ->
            DailyTotals(month.atDay(index + 1), spent.toBigInteger(), BigInteger.ZERO, 1)
        })

        assertEquals(listOf(2, 2, 2, 1, 3), debits.indices.map { heat.intensity(it + 1) })
    }

    @Test fun heatMapGroupsNeighboringAmountsWhenAllSpendingShadesAreUsed() {
        val month = YearMonth.of(2024, 2)
        val heat = SpendingHeatMap(month, (1..20).map { day ->
            DailyTotals(month.atDay(day), day.toBigInteger(), BigInteger.ZERO, 1)
        })
        val levels = (1..20).map(heat::intensity)

        assertEquals((1..SpendingHeatMap.MAX_INTENSITY).toList(), levels.distinct())
        assertEquals(levels.sorted(), levels)
    }

    @Test fun backupCadenceUsesCalendarMonthsAndYears() {
        assertEquals(LocalDate.of(2024, 2, 7), BackupCadence.WEEKLY.after(LocalDate.of(2024, 1, 31)))
        assertEquals(LocalDate.of(2024, 2, 29), BackupCadence.MONTHLY.after(LocalDate.of(2024, 1, 31)))
        assertEquals(LocalDate.of(2025, 2, 28), BackupCadence.YEARLY.after(LocalDate.of(2024, 2, 29)))
    }
}
