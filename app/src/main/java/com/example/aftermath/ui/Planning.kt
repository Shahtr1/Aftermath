package com.example.aftermath.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.aftermath.data.*
import com.example.aftermath.domain.*
import com.example.aftermath.feature.FinanceViewModel
import com.example.aftermath.ui.theme.Ink
import com.example.aftermath.ui.theme.Line
import com.example.aftermath.ui.theme.Muted
import java.math.BigInteger
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext

@Composable
fun BudgetPage(vm: FinanceViewModel, dashboard: Dashboard?, edit: (YearMonth) -> Unit) {
    val periods by remember { vm.ledger.dao.periods() }.collectAsStateWithLifecycle(emptyList())
    val revisions by remember { vm.ledger.dao.budgetRevisions() }.collectAsStateWithLifecycle(emptyList())
    val now = YearMonth.from(vm.ledger.today())
    var history by rememberSaveable { mutableStateOf(now.minusMonths(1).toString()) }
    val month = YearMonth.parse(history)
    val period = periods.find { it.month == history }
    val oldEntries by remember(period, month) {
        if (period == null) flowOf(emptyList()) else vm.ledger.search(EntryFilter(
            from = month.atDay(1), until = month.atEndOfMonth(), account = period.accountId, included = true, limit = -1))
    }.collectAsStateWithLifecycle(emptyList())
    val totals by produceState<Allowance?>(null, period, oldEntries) {
        value = period?.let {
            withContext(Dispatchers.Default) { BudgetEngine.calculate(it.amount, null, month.atEndOfMonth(), dailyTotals(oldEntries)) }
        }
    }
    Page {
        Section(vm, "budget.current", "Current monthly budget", true) {
            Metric("Configured", dashboard?.period?.amount?.let(Money::display) ?: "—")
            Metric("Recurring", dashboard?.config?.recurring?.let(Money::display) ?: "—")
            dashboard?.allowance?.let {
                Metric("Remaining", Money.display(it.remaining))
                Metric("Available today", Money.display(it.availableToday))
            }
            if (dashboard?.config?.accountId != null) IconAction("✎", "Edit current budget") { edit(now) }
            else Empty("Select a spending account in Settings.")
        }
        Section(vm, "budget.historical", "Historical budgets", summary = "${periods.count { it.month != now.toString() }} configured") {
            MonthControls(month, now.minusMonths(1)) { history = it.toString() }
            Metric("Historical budget", period?.amount?.let(Money::display) ?: "Budget not configured")
            totals?.let { Metric("Budget remaining", Money.display(it.remaining),
                "The historical budget plus included credits minus included debits for its spending account. Missing SMS activity can affect the result.") }
            if (dashboard?.config?.accountId != null) IconAction("✎", "Edit historical budget") { edit(month) }
        }
        Section(vm, "budget.revisions", "Budget modification history") {
            if (revisions.isEmpty()) Empty("No budget changes")
            revisions.forEach {
                Metric("${it.month} · ${it.action}", Money.display(it.amount))
                Text(timestamp(it.at), color = Muted)
            }
        }
    }
}

@Composable
fun BudgetForm(vm: FinanceViewModel, month: YearMonth, dashboard: Dashboard?, close: () -> Unit) {
    val periods by remember { vm.ledger.dao.periods() }.collectAsStateWithLifecycle(emptyList())
    val loaded = periods.firstOrNull { it.month == month.toString() }?.amount
    val initial = loaded?.let { java.math.BigDecimal.valueOf(it, 2) }?.toPlainString().orEmpty()
    var input by rememberSaveable { mutableStateOf<String?>(null) }
    val amount = input ?: initial
    var recurring by rememberSaveable { mutableStateOf(dashboard?.config?.recurring == null && month == YearMonth.from(vm.ledger.today())) }
    val canRecur = month == YearMonth.from(vm.ledger.today())
    val parsed = Money.parse(amount)
    val busy by vm.busy.collectAsStateWithLifecycle()
    FormLayout("Edit budget", input != null, parsed != null && dashboard?.config?.accountId != null,
        busy, close, {
            vm.action(after = close) { vm.ledger.updateBudget(month, requireNotNull(parsed), recurring && canRecur) }
        }) {
        Text(month.format(monthFormat), style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(amount, { input = it.take(25) }, Modifier.fillMaxWidth(), label = { Text("Budget in rupees") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
            isError = amount.isNotEmpty() && parsed == null)
        if (canRecur) {
            Toggle("This month and future months", recurring) { recurring = it }
        }
    }
}

@Composable
private fun rememberInsights(vm: FinanceViewModel, dashboard: Dashboard?): InsightSummary? {
    val account = dashboard?.config?.accountId
    val history by remember(account) {
        if (account == null) flowOf(emptyList()) else vm.ledger.observeAnalytics(account)
    }.collectAsStateWithLifecycle(emptyList())
    val summary by produceState<InsightSummary?>(null, dashboard?.allowance, dashboard?.day, dashboard?.config?.recurring, history) {
        value = withContext(Dispatchers.Default) {
            Insights.summarize(history, dashboard?.day ?: vm.ledger.today(), dashboard?.allowance, dashboard?.config?.recurring)
        }
    }
    return summary
}

@Composable
fun ForecastBlock(vm: FinanceViewModel, dashboard: Dashboard?) {
    ForecastDetails(rememberInsights(vm, dashboard)?.forecast)
}

@Composable
private fun ForecastDetails(forecast: Forecast?) {
    if (forecast == null) Empty("Insufficient current-month history for a forecast")
    else {
        Metric("Estimated month-end debits", Money.display(forecast.debits),
            "Projects the observed debit rate over the remaining calendar days. Future credits and irregular expenses can change the result.")
        Metric("Estimated budget remaining", Money.display(forecast.remaining))
        forecast.exhausted?.let { Metric("Estimated exhaustion", it.format(dateFormat)) }
    }
}

@Composable
fun InsightsPage(vm: FinanceViewModel, dashboard: Dashboard?) {
    val summary = rememberInsights(vm, dashboard)
    val account = dashboard?.config?.accountId
    val today = dashboard?.day ?: vm.ledger.today()
    val observed by remember(account, today) {
        if (account == null) flowOf(emptyList()) else vm.ledger.dao.watchObservedCharges(account, today.toEpochDay())
    }.collectAsStateWithLifecycle(emptyList())
    val recurring by produceState(emptyList(), observed) {
        value = withContext(Dispatchers.Default) { Insights.recurringCharges(observed) }
    }
    val recurringTotal = remember(recurring, today) { Insights.recentRecurringTotal(recurring, today) }
    Page {
        FinancialInsightsPanel(summary, recurringTotal, today, account != null)
        Section(vm, "insight.forecast", "Month-end forecast", true) { ForecastDetails(summary?.forecast) }
        Section(vm, "insight.months", "Monthly activity") {
            if (summary?.months.isNullOrEmpty()) Empty("No available spending account history")
            summary?.months?.forEach { month ->
                Text(month.month.format(monthFormat), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 14.dp))
                Metric("Debits", Money.display(month.debits))
                Metric("Credits", Money.display(month.credits))
                Metric("Net spending", Money.display(month.net), "Included debits minus included credits.")
                Text("${month.count} observed transactions", color = Muted)
            }
        }
        Section(vm, "insight.projections", "Longer-term forecasts") {
            if (summary?.estimatedBudget == null) Empty("At least three recent months with broad observed coverage are needed.")
            summary?.estimatedBudget?.let {
                Metric("Suggested monthly budget", Money.display(it),
                    "Median debits across consecutive recent months with activity spread across the month. Missing messages and financial changes can affect the estimate.")
            }
            summary?.projectedDebits?.forEach { (months, amount) ->
                Metric("$months-month estimated debits", Money.display(amount),
                    "Projects total debits over this horizon using the same number of qualifying prior months.")
            }
        }
        Section(vm, "insight.recurring", "Possible recurring debits") {
            if (recurring.isEmpty()) Empty("No monthly payment patterns found")
            recurring.take(12).forEach { charge ->
                Metric(charge.description, Money.display(charge.amount),
                    "One included debit with the same description and amount was observed in each of at least three consecutive months.")
                Text("Last observed ${charge.lastObserved.format(dateFormat)}", color = Muted)
            }
        }
        Section(vm, "insight.diagnostics", "Financial diagnostics") {
            summary?.averageObservedMonth?.let {
                Metric("Average observed month", Money.display(it), "Average recorded debits across months with activity, including partial months.")
            }
            summary?.averageObservedDay?.let {
                Metric("Average observed day", Money.display(it), "Average debits across dates with at least one included transaction.")
            }
            summary?.highest?.let { Metric("Highest · ${it.day.format(dateFormat)}", Money.display(it.debits)) }
            summary?.lowest?.let { Metric("Lowest · ${it.day.format(dateFormat)}", Money.display(it.debits)) }
            summary?.weekday?.toSortedMap()?.forEach { (day, amount) -> Metric(day.toString().lowercase().replaceFirstChar { it.uppercase() }, Money.display(amount)) }
            summary?.unusual?.forEach { Metric("Unusual · ${it.day.format(dateFormat)}", Money.display(it.debits),
                "Observed debits on this date were more than three times the median spending day.") }
        }
    }
}

@Composable
private fun FinancialInsightsPanel(
    summary: InsightSummary?, recurringTotal: BigInteger?, today: LocalDate, hasAccount: Boolean
) {
    val previousMonth = YearMonth.from(today).minusMonths(1)
    val monthChange = summary?.monthChangePercent
    val trend = when (monthChange?.signum()) {
        -1 -> "Spending is decreasing"
        1 -> "Spending is increasing"
        0 -> "Spending is steady"
        else -> "Spending trend"
    }
    val comparisonMonths = "${previousMonth.format(monthFormat)} vs ${previousMonth.minusMonths(1).format(monthFormat)}"
    val trendDetail = monthChange?.let {
        when (it.signum()) {
            -1 -> "${it.abs()}% lower recorded spending. $comparisonMonths."
            1 -> "$it% higher recorded spending. $comparisonMonths."
            else -> "Recorded spending was within 1%. $comparisonMonths."
        }
    } ?: "Two completed months with broad observed activity are needed."
    val weekendDetail = summary?.weekendChangePercent?.let {
        when (it.signum()) {
            -1 -> "${it.abs()}% lower spending per observed weekend day than weekday."
            1 -> "$it% higher spending per observed weekend day than weekday."
            else -> "Recorded spending per observed weekend day and weekday was within 1%."
        }
    } ?: "More observed weekend and weekday activity is needed."
    val projection = summary?.sixMonthBudgetBalance
    val projectedDebits = summary?.projectedDebits?.get(6)
    val projectionDetail = when {
        projection == null && projectedDebits != null -> "${Money.display(projectedDebits)} in estimated spending over six months."
        projection == null -> "Six months with broad observed activity are needed."
        projection.signum() < 0 -> "${Money.display(projection.abs())} in potential budget overspend over six months, excluding credits."
        else -> "${Money.display(projection)} in potential unused budget over six months, excluding credits."
    }
    FinancialPanel {
        Text("Financial insights", style = MaterialTheme.typography.titleLarge)
        if (!hasAccount) {
            Empty("Choose a spending account to see its financial insights.")
        } else {
            InsightRow(when (monthChange?.signum()) { -1 -> "↘"; 1 -> "↗"; else -> "→" }, trend, trendDetail)
            InsightRow("▦", "Weekend spending", weekendDetail)
            InsightRow("↻", "Recurring expenses", recurringTotal?.let {
                "${Money.display(it)} in likely monthly payments, based on recent recurring debits."
            } ?: "No recent monthly payment patterns found.")
            InsightRow("◎", "Recommended budget", summary?.estimatedBudget?.let {
                "${Money.display(it)} based on the median spending of recent months."
            } ?: "At least three months with broad observed activity are needed.")
            InsightRow("↗", "Six-month projection", projectionDetail)
        }
    }
}

@Composable
private fun InsightRow(symbol: String, title: String, detail: String) {
    HorizontalDivider(Modifier.padding(top = 13.dp), color = Line)
    Row(Modifier.padding(top = 13.dp), horizontalArrangement = Arrangement.spacedBy(11.dp)) {
        Text(symbol, Modifier.width(22.dp).clearAndSetSemantics {}, color = Muted,
            style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, color = Muted, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private val heatColors = listOf(
    Color(0xFF252A31), Color(0xFF324256), Color(0xFF465A73), Color(0xFF576F8E), Color(0xFF91A9C6)
)

@Composable
fun CalendarPage(vm: FinanceViewModel, open: (Long) -> Unit) {
    val now = YearMonth.from(vm.ledger.today())
    var key by rememberSaveable { mutableStateOf(now.toString()) }
    val month = YearMonth.parse(key)
    var day by rememberSaveable { mutableIntStateOf(vm.ledger.today().dayOfMonth) }
    val filter = remember(month) { EntryFilter(from = month.atDay(1), until = month.atEndOfMonth(), limit = -1) }
    val entries by remember(filter) { vm.ledger.search(filter) }.collectAsStateWithLifecycle(emptyList())
    val groups = remember(entries, month) {
        entries.filter { YearMonth.from(LocalDate.ofEpochDay(it.day)) == month }
            .groupBy { LocalDate.ofEpochDay(it.day).dayOfMonth }
    }
    val totals by produceState(emptyMap(), entries, month) {
        value = withContext(Dispatchers.Default) {
            dailyTotals(entries).filter { YearMonth.from(it.day) == month }.associateBy { it.day.dayOfMonth }
        }
    }
    val peak = totals.values.maxOfOrNull { it.debits }?.takeIf { it.signum() > 0 }
    val offset = month.atDay(1).dayOfWeek.value % 7
    val selectedDate = month.atDay(day.coerceAtMost(month.lengthOfMonth()))
    fun selectMonth(value: YearMonth) {
        key = value.toString()
        day = if (value == now) vm.ledger.today().dayOfMonth else 1
    }
    Page {
        FinancialPanel {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconAction("‹", "Previous month") { selectMonth(month.minusMonths(1)) }
                Text(month.format(monthFormat), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center)
                IconAction("›", "Next month", month < now) { selectMonth(month.plusMonths(1)) }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val days = listOf(DayOfWeek.SUNDAY) + DayOfWeek.entries.take(6)
                days.forEach { weekday ->
                    Text(weekday.getDisplayName(TextStyle.NARROW, Locale.ENGLISH),
                        Modifier.weight(1f).semantics { contentDescription = weekday.getDisplayName(TextStyle.FULL, Locale.ENGLISH) },
                        color = Muted, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val tileHeight = ((maxWidth - 24.dp) / 7).coerceIn(44.dp, 78.dp)
                val weeks = (offset + month.lengthOfMonth() + 6) / 7
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    repeat(weeks) { week ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            repeat(7) { column ->
                                val number = week * 7 + column - offset + 1
                                if (number !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f).height(tileHeight))
                                else {
                                    val total = totals[number]
                                    val level = if (peak == null || total == null) 0 else
                                        ((total.debits * 4.toBigInteger() + peak - BigInteger.ONE) / peak).toInt().coerceIn(0, 4)
                                    val summary = if (total == null) "No observed transactions" else
                                        "${total.count} transactions, ${Money.display(total.debits)} in debits"
                                    val isSelected = number == selectedDate.dayOfMonth
                                    Surface(
                                        onClick = { day = number },
                                        modifier = Modifier.weight(1f).height(tileHeight).semantics {
                                            contentDescription = "${month.atDay(number).format(dateFormat)}, $summary"
                                            selected = isSelected
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        color = heatColors[level],
                                        contentColor = if (level == heatColors.lastIndex) Ink else MaterialTheme.colorScheme.onSurface,
                                        border = if (isSelected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(number.toString(), Modifier.clearAndSetSemantics {},
                                                style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Low spending", color = Muted, style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    heatColors.forEach { color -> Box(Modifier.size(8.dp).background(color, CircleShape)) }
                }
                Text("High spending", color = Muted, style = MaterialTheme.typography.labelSmall)
            }
            HorizontalDivider(color = Line)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(selectedDate.format(dateFormat), Modifier.weight(1f).padding(top = 10.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.titleMedium)
                if (month != now) IconAction("↺", "Current month") { selectMonth(now) }
            }
            totals[selectedDate.dayOfMonth]?.let {
                Metric("Debits", Money.display(it.debits))
                Metric("Credits", Money.display(it.credits))
                Metric("Net spending", Money.display(it.net))
                Metric("Transactions", it.count.toString())
            } ?: Empty("No transactions observed on this date")
        }
        groups[selectedDate.dayOfMonth]?.forEach { EntryRow(it) { open(it.id) } }
    }
}
