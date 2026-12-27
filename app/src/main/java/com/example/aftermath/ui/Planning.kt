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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.aftermath.data.*
import com.example.aftermath.domain.*
import com.example.aftermath.feature.FinanceViewModel
import com.example.aftermath.ui.theme.Line
import com.example.aftermath.ui.theme.Muted
import com.example.aftermath.ui.theme.SpendingHeatColors
import com.example.aftermath.ui.theme.SpendingHeatLabels
import com.example.aftermath.ui.theme.spendingHeatContentColor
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
fun BudgetPage(vm: FinanceViewModel, dashboard: Dashboard?, openEntry: (Long) -> Unit,
               chooseAccount: () -> Unit, edit: (YearMonth) -> Unit) {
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
        Section(vm, "budget.current", "Current monthly budget", true, icon = FinanceIcon.Budget) {
            dashboard?.allowance?.let { allowance ->
                Text("Budget remaining", color = Muted, style = MaterialTheme.typography.bodyMedium)
                Text(Money.display(allowance.remaining), style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.padding(bottom = 6.dp))
            }
            Metric("Configured", dashboard?.period?.amount?.let(Money::display) ?: "—")
            Metric("Recurring", dashboard?.config?.recurring?.let(Money::display) ?: "—")
            dashboard?.allowance?.let {
                Metric("Available today", Money.display(it.availableToday))
            }
            if (dashboard?.config?.accountId != null) OutlinedButton(onClick = { edit(now) }, modifier = Modifier.padding(top = 4.dp)) {
                AppIcon(FinanceIcon.Edit, Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text("Edit current budget")
            }
            else Empty("Select a spending account in Settings.")
        }
        PlannedBillsSection(vm, dashboard, openEntry, chooseAccount)
        Section(vm, "budget.historical", "Historical budgets", summary = "${periods.count { it.month != now.toString() }} configured") {
            MonthControls(month, now.minusMonths(1)) { history = it.toString() }
            Metric("Historical budget", period?.amount?.let(Money::display) ?: "Budget not configured")
            totals?.let { Metric("Budget remaining", Money.display(it.remaining),
                "The historical budget plus included credits minus included debits for its spending account. Missing SMS activity can affect the result.") }
            if (dashboard?.config?.accountId != null) IconAction(FinanceIcon.Edit, "Edit historical budget") { edit(month) }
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
    val today = dashboard?.day ?: vm.ledger.today()
    return key(account, today) {
        val history by remember {
            if (account == null) flowOf(emptyList()) else vm.ledger.observeAnalytics(account)
        }.collectAsStateWithLifecycle(emptyList())
        val summary by produceState<InsightSummary?>(null, dashboard?.allowance, dashboard?.config?.recurring, history) {
            value = withContext(Dispatchers.Default) {
                Insights.summarize(history, today, dashboard?.allowance, dashboard?.config?.recurring)
            }
        }
        summary
    }
}

@Composable
fun InsightsPage(vm: FinanceViewModel, dashboard: Dashboard?) {
    val summary = rememberInsights(vm, dashboard)
    val account = dashboard?.config?.accountId
    val today = dashboard?.day ?: vm.ledger.today()
    val recurring by rememberRecurringCharges(vm, account, today)
    val recurringTotal = remember(recurring, today) { Insights.recentRecurringTotal(recurring, today) }
    Page {
        SpendingChart(summary?.months.orEmpty(), YearMonth.from(today))
        FinancialInsightsPanel(summary, recurringTotal, account != null)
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
    }
}

@Composable
private fun FinancialInsightsPanel(
    summary: InsightSummary?, recurringTotal: BigInteger?, hasAccount: Boolean
) {
    val coveredMonths = summary?.completedMonthsWithCoverage.orEmpty()
    val recentMonth = coveredMonths.firstOrNull()
    val baselineMonth = coveredMonths.getOrNull(1)
    val monthChange = summary?.monthChangePercent
    val direction = monthChange?.signum() ?: if (recentMonth != null && baselineMonth != null) {
        recentMonth.debits.compareTo(baselineMonth.debits)
    } else null
    val trend = when (direction) {
        -1 -> "Spending is decreasing"
        1 -> "Spending is increasing"
        0 -> "Spending is steady"
        else -> "Spending trend"
    }
    val trendDetail = if (recentMonth != null && baselineMonth != null) {
        val comparisonMonths = "${recentMonth.month.format(monthFormat)} vs ${baselineMonth.month.format(monthFormat)}"
        val comparison = when {
            recentMonth.debits == baselineMonth.debits -> "Same recorded spending"
            monthChange == null -> "${Money.display(recentMonth.debits)} vs ${Money.display(baselineMonth.debits)} in recorded debits"
            monthChange.signum() < 0 -> "${monthChange.abs()}% lower recorded spending"
            monthChange.signum() > 0 -> "$monthChange% higher recorded spending"
            else -> "Recorded spending was within 1%"
        }
        "$comparison. $comparisonMonths."
    } else "Needs two consecutive completed months with broad recorded activity."
    val projection = summary?.sixMonthBudgetBalance
    val projectedDebits = summary?.projectedDebits?.get(6)
    val projectionDetail = when {
        projectedDebits == null -> "Needs six consecutive completed months with broad recorded activity."
        projection == null -> "${Money.display(projectedDebits)} estimated from the last six months of recorded debits."
        projection.signum() < 0 -> "${Money.display(projection.abs())} over recurring budget if recent debits repeat."
        projection.signum() > 0 -> "${Money.display(projection)} under recurring budget if recent debits repeat."
        else -> "Recent debits match six months of your recurring budget."
    }
    FinancialPanel {
        Text("Financial insights", style = MaterialTheme.typography.titleLarge)
        if (!hasAccount) {
            Empty("Choose a spending account to see its financial insights.")
        } else {
            InsightRow(when (direction) {
                -1 -> FinanceIcon.TrendDown
                1 -> FinanceIcon.TrendUp
                else -> FinanceIcon.Insights
            }, trend, trendDetail)
            InsightRow(FinanceIcon.Refresh, "Recurring expenses", recurringTotal?.let {
                "${Money.display(it)} per month estimated from recent recurring debits."
            } ?: "No recent monthly payment patterns found.")
            InsightRow(FinanceIcon.Target, "Recommended budget", summary?.estimatedBudget?.let {
                "${Money.display(it)} per month, the median of ${coveredMonths.size} months of recorded debits."
            } ?: "Needs three consecutive completed months with broad recorded activity.")
            InsightRow(FinanceIcon.TrendUp, "Six-month projection", projectionDetail)
        }
    }
}

@Composable
private fun InsightRow(icon: FinanceIcon, title: String, detail: String) {
    HorizontalDivider(Modifier.padding(top = 13.dp), color = Line)
    Row(Modifier.padding(top = 13.dp), horizontalArrangement = Arrangement.spacedBy(11.dp)) {
        IconTile(icon)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, color = Muted, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
fun CalendarPage(vm: FinanceViewModel, open: (Long) -> Unit, initialMonth: YearMonth?) {
    val today = vm.ledger.today()
    val now = YearMonth.from(today)
    val startingMonth = initialMonth ?: now
    var key by rememberSaveable { mutableStateOf(startingMonth.toString()) }
    val month = YearMonth.parse(key)
    var day by rememberSaveable { mutableIntStateOf(if (startingMonth == now) today.dayOfMonth else 1) }
    val filter = remember(month) { EntryFilter(from = month.atDay(1), until = month.atEndOfMonth(), limit = -1) }
    val entries by remember(filter) { vm.ledger.search(filter) }.collectAsStateWithLifecycle(emptyList())
    val groups = remember(entries, month) {
        entries.filter { YearMonth.from(LocalDate.ofEpochDay(it.day)) == month }
            .groupBy { LocalDate.ofEpochDay(it.day).dayOfMonth }
    }
    val heatMap by produceState(SpendingHeatMap(month, emptyList()), entries, month) {
        value = withContext(Dispatchers.Default) { SpendingHeatMap(month, dailyTotals(entries)) }
    }
    val monthHeatMap = heatMap.takeIf { it.month == month } ?: SpendingHeatMap(month, emptyList())
    val totals = monthHeatMap.byDay
    val selectedDate = month.atDay(day.coerceAtMost(month.lengthOfMonth()))
    fun selectMonth(value: YearMonth) {
        key = value.toString()
        day = if (value == now) today.dayOfMonth else 1
    }
    Page {
        FinancialPanel {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconAction(FinanceIcon.Left, "Previous month") { selectMonth(month.minusMonths(1)) }
                Text(month.format(monthFormat), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center)
                IconAction(FinanceIcon.Right, "Next month", month < now) { selectMonth(month.plusMonths(1)) }
            }
            Text("Total spending", color = Muted, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 6.dp))
            Text(if (totals.isEmpty()) "—" else Money.display(monthHeatMap.totalDebits),
                style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(bottom = 6.dp))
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
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    repeat(monthHeatMap.weeks) { week ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            repeat(7) { column ->
                                val number = monthHeatMap.dayAt(week, column)
                                if (number == null) Spacer(Modifier.weight(1f).height(tileHeight))
                                else {
                                    val total = totals[number]
                                    val level = monthHeatMap.intensity(number)
                                    val summary = if (total == null) "No observed transactions" else
                                        "${total.count} transactions, ${Money.display(total.debits)} in debits"
                                    val isSelected = number == selectedDate.dayOfMonth
                                    val isToday = month == now && number == today.dayOfMonth
                                    val dateColor = spendingHeatContentColor(level, MaterialTheme.colorScheme.onSurface)
                                    Surface(
                                        onClick = { day = number },
                                        modifier = Modifier.weight(1f).height(tileHeight).semantics {
                                            val prefix = if (isToday) "Today, " else ""
                                            contentDescription = "$prefix${month.atDay(number).format(dateFormat)}, $summary"
                                            selected = isSelected
                                        },
                                        shape = MaterialTheme.shapes.small,
                                        color = SpendingHeatColors[level],
                                        contentColor = dateColor,
                                        border = when {
                                            isSelected -> BorderStroke(1.5.dp, dateColor)
                                            isToday -> BorderStroke(1.dp, dateColor)
                                            else -> null
                                        }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(number.toString(), Modifier.clearAndSetSemantics {},
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = if (level == SpendingHeatMap.MAX_INTENSITY) FontWeight.Bold else null)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                SpendingHeatColors.forEachIndexed { level, color ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.fillMaxWidth().height(8.dp).background(color, CircleShape))
                        Text(SpendingHeatLabels[level], Modifier.fillMaxWidth(), color = Muted,
                            style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                    }
                }
            }
            HorizontalDivider(color = Line)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(selectedDate.format(dateFormat), Modifier.weight(1f).padding(top = 10.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.titleMedium)
                if (month != now) IconAction(FinanceIcon.Refresh, "Current month") { selectMonth(now) }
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
