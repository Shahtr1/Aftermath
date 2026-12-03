package com.example.aftermath.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.clickable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.aftermath.data.*
import com.example.aftermath.domain.*
import com.example.aftermath.feature.FinanceViewModel
import com.example.aftermath.ui.theme.Muted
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
    val summary by produceState<InsightSummary?>(null, dashboard?.allowance, dashboard?.day, history) {
        value = withContext(Dispatchers.Default) { Insights.summarize(history, dashboard?.day ?: vm.ledger.today(), dashboard?.allowance) }
    }
    return summary
}

@Composable
fun ForecastBlock(vm: FinanceViewModel, dashboard: Dashboard?) {
    val summary = rememberInsights(vm, dashboard)
    val forecast = summary?.forecast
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
    Page {
        Section(vm, "insight.forecast", "Month-end forecast", true) { ForecastBlock(vm, dashboard) }
        Section(vm, "insight.months", "Monthly activity", true) {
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
            val account = dashboard?.config?.accountId
            val today = dashboard?.day ?: vm.ledger.today()
            val observed by remember(account, today) {
                if (account == null) flowOf(emptyList()) else vm.ledger.dao.watchObservedCharges(account, today.toEpochDay())
            }.collectAsStateWithLifecycle(emptyList())
            val patterns by produceState(emptyList(), observed) {
                value = withContext(Dispatchers.Default) { Insights.recurringCharges(observed) }
            }
            if (patterns.isEmpty()) Empty("No monthly payment patterns found")
            patterns.forEach { charge ->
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
fun CalendarPage(vm: FinanceViewModel, open: (Long) -> Unit) {
    val now = YearMonth.from(vm.ledger.today())
    var key by rememberSaveable { mutableStateOf(now.toString()) }
    val month = YearMonth.parse(key)
    var day by rememberSaveable { mutableIntStateOf(vm.ledger.today().dayOfMonth) }
    val filter = remember(month) { EntryFilter(from = month.atDay(1), until = month.atEndOfMonth(), limit = -1) }
    val entries by remember(filter) { vm.ledger.search(filter) }.collectAsStateWithLifecycle(emptyList())
    val groups = remember(entries) { entries.groupBy { LocalDate.ofEpochDay(it.day).dayOfMonth } }
    val totals by produceState(emptyMap(), entries) {
        value = withContext(Dispatchers.Default) { dailyTotals(entries).associateBy { it.day.dayOfMonth } }
    }
    val peak = totals.values.maxOfOrNull { it.debits }?.takeIf { it.signum() > 0 }
    val offset = month.atDay(1).dayOfWeek.value - 1
    Page {
        MonthControls(month, now) { key = it.toString(); day = if (it == now) vm.ledger.today().dayOfMonth else 1 }
        Row(Modifier.fillMaxWidth()) { listOf("M","T","W","T","F","S","S").forEach { Text(it, Modifier.weight(1f), color = Muted) } }
        val weeks = (offset + month.lengthOfMonth() + 6) / 7
        repeat(weeks) { week ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                repeat(7) { column ->
                    val number = week * 7 + column - offset + 1
                    if (number !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f))
                    else {
                        val total = totals[number]
                        val intensity = if (peak == null || total == null) 0 else
                            ((total.debits * 4.toBigInteger() + peak - java.math.BigInteger.ONE) / peak).toInt()
                        val summary = if (total == null) "No observed transactions" else
                            "${total.count} transactions, ${Money.display(total.debits)} debits"
                        Surface(color = if (day == number) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.surface.copy(alpha = .15f + intensity * .2f),
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).clickable { day = number }
                                .semantics { contentDescription = "$number, $summary" }) {
                            Box(contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(number.toString())
                                    Text(if (total == null) "·" else if (intensity == 0) "+" else "▏".repeat(intensity),
                                        style = MaterialTheme.typography.labelSmall, color = Muted)
                                }
                            }
                        }
                    }
                }
            }
        }
        Text(month.atDay(day.coerceAtMost(month.lengthOfMonth())).format(dateFormat), style = MaterialTheme.typography.titleLarge)
        totals[day]?.let {
            Metric("Debits", Money.display(it.debits)); Metric("Credits", Money.display(it.credits))
            Metric("Net spending", Money.display(it.net)); Metric("Transactions", it.count.toString())
        }
        if (groups[day].isNullOrEmpty()) Empty("No transactions observed on this date")
        groups[day]?.forEach { EntryRow(it) { open(it.id) } }
    }
}
