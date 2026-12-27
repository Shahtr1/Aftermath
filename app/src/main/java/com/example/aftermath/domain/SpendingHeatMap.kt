package com.example.aftermath.domain

import java.math.BigInteger
import java.time.YearMonth
import kotlin.math.roundToInt

class SpendingHeatMap(val month: YearMonth, totals: List<DailyTotals>) {
    val byDay = totals.filter { YearMonth.from(it.day) == month }.associateBy { it.day.dayOfMonth }
    val totalDebits = byDay.values.fold(BigInteger.ZERO) { total, day -> total + day.debits }
    private val intensityByDebit = byDay.values.map { it.debits }
        .filter { it.signum() > 0 }
        .distinct()
        .sorted()
        .let { amounts ->
            // Rank distinct amounts so a large purchase cannot flatten the rest of the month.
            amounts.mapIndexed { rank, amount ->
                val level = if (amounts.size == 1) MAX_INTENSITY else
                    1 + (rank.toDouble() / amounts.lastIndex * (MAX_INTENSITY - 1)).roundToInt()
                amount to level
            }.toMap()
        }
    private val offset = month.atDay(1).dayOfWeek.value % 7
    val weeks = (offset + month.lengthOfMonth() + 6) / 7

    fun dayAt(week: Int, column: Int): Int? =
        (week * 7 + column - offset + 1).takeIf { it in 1..month.lengthOfMonth() }

    fun intensity(day: Int): Int {
        val spent = byDay[day]?.debits ?: return 0
        return intensityByDebit[spent] ?: 0
    }

    companion object {
        const val MAX_INTENSITY = 3
    }
}
