package com.example.aftermath.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.aftermath.domain.Money
import com.example.aftermath.domain.MonthRecord
import com.example.aftermath.ui.theme.AppCredit
import com.example.aftermath.ui.theme.AppDebit
import com.example.aftermath.ui.theme.Line
import com.example.aftermath.ui.theme.Muted
import java.math.BigInteger
import java.math.MathContext
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class ChartSeries(val label: String) {
    DEBITS("Debits"), CREDITS("Credits");

    fun value(record: MonthRecord): BigInteger = when (this) {
        DEBITS -> record.debits
        CREDITS -> record.credits
    }
}

private val chartMonthFormat = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)

@Composable
internal fun SpendingChart(records: List<MonthRecord>, currentMonth: YearMonth) {
    if (records.isEmpty()) return
    val byMonth = remember(records) { records.associateBy { it.month } }
    val lastObserved = records.maxOf { it.month }
    val end = if (lastObserved < currentMonth.minusMonths(5)) lastObserved else currentMonth
    val months = remember(end) { (5L downTo 0L).map(end::minusMonths) }
    var chosenMonth by rememberSaveable(end.toString()) { mutableStateOf(lastObserved.toString()) }
    var series by rememberSaveable { mutableStateOf(ChartSeries.DEBITS) }
    val selected = YearMonth.parse(chosenMonth)
    val observed = byMonth[selected]
    val maximum = months.mapNotNull { byMonth[it]?.let(series::value) }.maxOrNull() ?: BigInteger.ZERO
    val accent = if (series == ChartSeries.DEBITS) AppDebit else AppCredit

    FinancialPanel {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Spending over time", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChartSeries.entries.forEach { option ->
                    FilterChip(selected = series == option, onClick = { series = option }, label = { Text(option.label) })
                }
            }
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                months.forEach { month ->
                    val amount = byMonth[month]?.let(series::value)
                    val fraction = if (maximum.signum() > 0 && amount != null) {
                        amount.toBigDecimal().divide(maximum.toBigDecimal(), MathContext.DECIMAL64).toFloat()
                    } else 0f
                    val description = "${month.format(monthFormat)}, ${amount?.let(Money::display) ?: "No recorded transactions"}"
                    Column(
                        modifier = Modifier.weight(1f).selectable(month == selected, role = Role.Tab,
                            onClick = { chosenMonth = month.toString() }).semantics { contentDescription = description }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(Modifier.fillMaxWidth().height(108.dp), contentAlignment = Alignment.BottomCenter) {
                            val barHeight = if (fraction > 0f) (104.dp * fraction).coerceAtLeast(4.dp) else 2.dp
                            val color = when {
                                amount == null -> Line
                                month == selected -> accent
                                else -> accent.copy(alpha = .36f)
                            }
                            Box(Modifier.fillMaxWidth(.66f).height(barHeight).background(color, RoundedCornerShape(4.dp)))
                        }
                        Text(month.format(chartMonthFormat), Modifier.padding(top = 7.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (month == selected) MaterialTheme.colorScheme.onSurface else Muted)
                    }
                }
            }
            HorizontalDivider(color = Line)
            Text(selected.format(monthFormat) + if (selected == currentMonth) " so far" else "",
                style = MaterialTheme.typography.titleMedium)
            if (observed == null) {
                Text("No recorded transactions for this month", style = MaterialTheme.typography.bodyMedium, color = Muted)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Debits", color = Muted, style = MaterialTheme.typography.bodySmall)
                        Text(Money.display(observed.debits), style = MaterialTheme.typography.titleMedium)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Credits", color = Muted, style = MaterialTheme.typography.bodySmall)
                        Text(Money.display(observed.credits), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}
