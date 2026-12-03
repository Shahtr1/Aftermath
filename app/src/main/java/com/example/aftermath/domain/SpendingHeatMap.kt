package com.example.aftermath.domain

import java.math.BigInteger
import java.time.YearMonth

class SpendingHeatMap(val month: YearMonth, totals: List<DailyTotals>) {
    val byDay = totals.filter { YearMonth.from(it.day) == month }.associateBy { it.day.dayOfMonth }
    val totalDebits = byDay.values.fold(BigInteger.ZERO) { total, day -> total + day.debits }
    private val peak = byDay.values.maxOfOrNull { it.debits } ?: BigInteger.ZERO
    private val offset = month.atDay(1).dayOfWeek.value % 7
    val weeks = (offset + month.lengthOfMonth() + 6) / 7

    fun dayAt(week: Int, column: Int): Int? =
        (week * 7 + column - offset + 1).takeIf { it in 1..month.lengthOfMonth() }

    fun intensity(day: Int): Int {
        val spent = byDay[day]?.debits ?: return 0
        if (spent.signum() <= 0 || peak.signum() <= 0) return 0
        return ((spent * 4.toBigInteger() + peak - BigInteger.ONE) / peak).toInt()
    }
}
