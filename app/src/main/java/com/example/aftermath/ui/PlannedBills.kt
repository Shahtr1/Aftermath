package com.example.aftermath.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.aftermath.core.database.Entry
import com.example.aftermath.core.database.PlannedBill
import com.example.aftermath.data.Dashboard
import com.example.aftermath.data.EntryFilter
import com.example.aftermath.data.PlannedBillStatus
import com.example.aftermath.data.isCurrentBillDebit
import com.example.aftermath.domain.Direction
import com.example.aftermath.domain.Insights
import com.example.aftermath.domain.Money
import com.example.aftermath.domain.RecurringCharge
import com.example.aftermath.domain.billMatchDescription
import com.example.aftermath.domain.billPaymentDescription
import com.example.aftermath.feature.FinanceViewModel
import com.example.aftermath.ui.theme.Line
import com.example.aftermath.ui.theme.Muted
import com.example.aftermath.ui.theme.Signal
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext

@Composable
internal fun rememberRecurringCharges(vm: FinanceViewModel, account: Long?, today: LocalDate): State<List<RecurringCharge>> = key(account, today) {
    val observed by remember {
        if (account == null) flowOf(emptyList()) else vm.ledger.dao.watchObservedCharges(account, today.toEpochDay())
    }.collectAsStateWithLifecycle(emptyList())
    produceState(emptyList(), observed) {
        value = withContext(Dispatchers.Default) { Insights.recurringCharges(observed) }
    }
}

private sealed interface BillDialog {
    data object Add : BillDialog
    data class Edit(val bill: PlannedBill, val payment: Entry? = null) : BillDialog
    data class Detail(val id: Long) : BillDialog
    data class PickPayment(val bill: PlannedBill? = null) : BillDialog
    data class ConfirmPayment(val bill: PlannedBill, val payment: Entry) : BillDialog
    data class Payments(val bill: PlannedBill? = null) : BillDialog
    data class Remove(val bill: PlannedBill) : BillDialog
}

@Composable
internal fun PlannedBillsSection(vm: FinanceViewModel, dashboard: Dashboard?, openEntry: (Long) -> Unit,
                                 chooseAccount: () -> Unit) {
    if (dashboard == null) return
    val account = dashboard.config.accountId
    if (account == null) {
        FinancialPanel {
            Text("Planned monthly bills", style = MaterialTheme.typography.titleLarge)
            Text("Choose the account you use to pay your bills.", Modifier.padding(top = 6.dp), color = Muted)
            Button(onClick = chooseAccount, modifier = Modifier.padding(top = 8.dp)) { Text("Choose a spending account") }
        }
        return
    }
    val statuses = dashboard.plannedBills
    val busy by vm.busy.collectAsStateWithLifecycle()
    var dialog by remember(account) { mutableStateOf<BillDialog?>(null) }
    val close = { dialog = null }
    MonthlyBillsOverview(YearMonth.from(dashboard.day), statuses, dashboard.allowance?.everydayRemaining,
        add = { dialog = BillDialog.Add }, payments = { dialog = BillDialog.Payments() },
        open = { dialog = BillDialog.Detail(it) })

    when (val current = dialog) {
        BillDialog.Add -> {
            val recurring by rememberRecurringCharges(vm, account, dashboard.day)
            val previousMonth = YearMonth.from(dashboard.day).minusMonths(1)
            val suggestions = recurring.filter { charge ->
                YearMonth.from(charge.lastObserved) >= previousMonth && statuses.none { status ->
                    val bill = status.bill
                    bill.amount == charge.amount && billMatchDescription(bill.matchDescription ?: bill.name) ==
                        billMatchDescription(charge.description)
                }
            }.take(8)
            AddBillOptions(close, fromPayment = { dialog = BillDialog.PickPayment() },
                manually = { dialog = BillDialog.Edit(PlannedBill(accountId = account, name = "", amount = 0)) },
                suggestions = suggestions, useSuggestion = { charge ->
                    dialog = BillDialog.Edit(PlannedBill(accountId = account, name = charge.description.trim().take(80),
                        amount = charge.amount, matchDescription = charge.description.trim().take(200)))
                })
        }
        is BillDialog.Edit -> {
            val cancel = { dialog = if (current.bill.id == 0L) BillDialog.Add else BillDialog.Detail(current.bill.id) }
            PlannedBillEditor(current.bill, busy, cancel, current.payment) { name, amount, match ->
                var savedId = current.bill.id
                vm.action(after = { dialog = BillDialog.Detail(savedId) }) {
                    savedId = vm.ledger.savePlannedBill(current.bill.id.takeIf { it != 0L }, account, name, amount,
                        match, current.payment?.id)
                }
            }
        }
        is BillDialog.Detail -> statuses.firstOrNull { it.bill.id == current.id }?.let { status ->
            BillDetails(status, busy, close, findPayment = { dialog = BillDialog.PickPayment(status.bill) },
                payments = { dialog = BillDialog.Payments(status.bill) }, edit = { dialog = BillDialog.Edit(status.bill) },
                remove = { dialog = BillDialog.Remove(status.bill) })
        }
        is BillDialog.PickPayment -> {
            val back = { dialog = current.bill?.let { BillDialog.Detail(it.id) } ?: BillDialog.Add }
            MonthPayments(vm, dashboard, choosing = true, bill = current.bill, close = back) { entry ->
                val description = billPaymentDescription(entry.description).orEmpty()
                dialog = current.bill?.let { BillDialog.ConfirmPayment(it, entry) }
                    ?: BillDialog.Edit(PlannedBill(accountId = account, name = description.take(80),
                        amount = entry.amount, matchDescription = description.takeIf { it.length in 3..200 }), entry)
            }
        }
        is BillDialog.ConfirmPayment -> {
            val bill = current.bill
            AlertDialog(onDismissRequest = { if (!busy) dialog = BillDialog.Detail(bill.id) },
                title = { Text("Apply payment to ${bill.name}?") },
                text = { Text("${Money.display(current.payment.amount)} from ${LocalDate.ofEpochDay(current.payment.day).format(dateFormat)} will count toward this month’s bill.") },
                dismissButton = { TextButton(onClick = { dialog = BillDialog.Detail(bill.id) }, enabled = !busy) { Text("Cancel") } },
                confirmButton = { Button(enabled = !busy, onClick = {
                    vm.action(after = { dialog = BillDialog.Detail(bill.id) }) {
                        vm.ledger.assignPlannedBill(current.payment.id, bill.id, onlyUnassigned = true)
                    }
                }) { Text("Apply payment") } })
        }
        is BillDialog.Payments -> {
            val back = { dialog = current.bill?.let { BillDialog.Detail(it.id) } }
            MonthPayments(vm, dashboard, choosing = false, bill = current.bill, close = back) { entry ->
                dialog = null
                openEntry(entry.id)
            }
        }
        is BillDialog.Remove -> Confirm("Remove ${current.bill.name}?",
            "This releases any money set aside for this bill and stops planning for it in future months. Past payments stay in your transactions.",
            "Remove bill", { dialog = BillDialog.Detail(current.bill.id) }) {
            vm.action(after = close) { vm.ledger.removePlannedBill(current.bill.id) }
        }
        null -> Unit
    }
}

@Composable
private fun MonthPayments(vm: FinanceViewModel, dashboard: Dashboard, choosing: Boolean, bill: PlannedBill?, close: () -> Unit,
                          select: (Entry) -> Unit) {
    val today = dashboard.day
    val account = dashboard.config.accountId ?: return
    val first = YearMonth.from(today).atDay(1)
    key(account, today) {
        val entries by remember {
            vm.ledger.search(EntryFilter(from = first, until = today, account = account,
                direction = Direction.DEBIT, included = true, limit = -1))
        }.collectAsStateWithLifecycle(initialValue = null)
        val linkedBills = remember(dashboard.plannedBills) {
            buildMap {
                dashboard.plannedBills.forEach { status ->
                    status.manualPaymentIds.forEach { put(it, status.bill.name) }
                    status.automaticPaymentId?.let { put(it, status.bill.name) }
                }
            }
        }
        val status = dashboard.plannedBills.firstOrNull { it.bill.id == bill?.id }
        val listedEntries = if (!choosing && bill != null) entries?.filter { status?.includesPayment(it.id) == true }
            else entries
        MonthPaymentsDialog(YearMonth.from(today), listedEntries, linkedBills, choosing, close, bill?.name, select)
    }
}

@Composable
internal fun MonthPaymentsDialog(month: YearMonth, entries: List<Entry>?, linkedBills: Map<Long, String>,
                                 choosing: Boolean, close: () -> Unit, billName: String? = null, select: (Entry) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var linkedOnly by rememberSaveable { mutableStateOf(false) }
    val visibleEntries = remember(entries, linkedBills, choosing, linkedOnly, query) {
        val term = query.trim()
        val amount = Money.parse(term.removePrefix("₹").trim())
        entries?.filter { entry ->
            val bill = linkedBills[entry.id]
            val categoryMatches = when {
                choosing -> bill == null
                linkedOnly -> bill != null
                else -> true
            }
            categoryMatches && (term.isEmpty() || entry.description.contains(term, ignoreCase = true) ||
                bill?.contains(term, ignoreCase = true) == true || entry.amount == amount)
        }
    }

    AlertDialog(
        onDismissRequest = close,
        title = { Text(when {
            choosing -> "Choose a payment"
            billName != null -> "Payments for $billName"
            else -> "Payments this month"
        }) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(month.format(monthFormat), color = Muted)
                if (choosing) Text(if (billName == null) "Choose a payment to fill in the bill details."
                    else "Choose the transaction that paid $billName.", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(query, { query = it.take(120) }, Modifier.fillMaxWidth(),
                    label = { Text("Search payments") }, singleLine = true,
                    leadingIcon = { AppIcon(FinanceIcon.Search, tint = Muted) })
                if (!choosing && billName == null) FilterChip(linkedOnly, { linkedOnly = !linkedOnly }, { Text("Bill payments only") })
                when {
                    visibleEntries == null -> Empty("Loading payments")
                    visibleEntries.isEmpty() -> Empty(when {
                        query.isNotBlank() -> "No payments match your search"
                        choosing -> "No payments available to assign this month"
                        linkedOnly || billName != null -> "No bill payments this month"
                        else -> "No recorded spending this month"
                    })
                    else -> LazyColumn(Modifier.heightIn(max = 340.dp)) {
                        items(visibleEntries, key = Entry::id) { entry ->
                            Column(Modifier.fillMaxWidth().clickable { select(entry) }.padding(vertical = 10.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(billPaymentDescription(entry.description) ?: "Debit", Modifier.weight(1f))
                                    Text(Money.display(entry.amount))
                                }
                                val date = LocalDate.ofEpochDay(entry.day).format(dateFormat)
                                val caption = linkedBills[entry.id]?.let { "$date · $it" } ?: date
                                Text(caption, color = Muted, style = MaterialTheme.typography.bodySmall)
                            }
                            HorizontalDivider(color = Line)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(if (choosing) "Cancel" else "Close") } }
    )
}

@Composable
internal fun PlannedBillEditor(bill: PlannedBill, busy: Boolean, close: () -> Unit,
                               payment: Entry? = null, save: (String, Long, String?) -> Unit) {
    var name by rememberSaveable { mutableStateOf(bill.name) }
    var amount by rememberSaveable {
        mutableStateOf(bill.amount.takeIf { it > 0 }?.let { BigDecimal.valueOf(it, 2).toPlainString() }.orEmpty())
    }
    var match by rememberSaveable { mutableStateOf(bill.matchDescription.orEmpty()) }
    var autoMatch by rememberSaveable { mutableStateOf(!bill.matchDescription.isNullOrBlank()) }
    val parsed = Money.parse(amount)?.takeIf { it > 0 }
    val description = match.trim().takeIf { autoMatch && it.isNotEmpty() }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(if (bill.id == 0L) "Bill details" else "Edit bill") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth(),
                    label = { Text("Bill name") }, singleLine = true, enabled = !busy)
                OutlinedTextField(amount, { amount = it.take(25) }, Modifier.fillMaxWidth(),
                    label = { Text("Monthly amount (₹)") }, singleLine = true, enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = amount.isNotEmpty() && parsed == null)
                if (payment != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Payment to apply this month", style = MaterialTheme.typography.titleMedium)
                        val date = LocalDate.ofEpochDay(payment.day).format(dateFormat)
                        Text("${Money.display(payment.amount)} · $date", color = Muted, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Row(Modifier.fillMaxWidth().toggleable(autoMatch, enabled = !busy, role = Role.Switch,
                    onValueChange = { autoMatch = it }).heightIn(min = 52.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Find payments automatically", Modifier.weight(1f))
                    Switch(checked = autoMatch, onCheckedChange = null, enabled = !busy)
                }
                if (autoMatch) {
                    OutlinedTextField(match, { match = it.take(200) }, Modifier.fillMaxWidth(),
                        label = { Text("Transaction description") }, singleLine = true, enabled = !busy,
                        isError = match.isNotBlank() && (description?.length ?: 0) < 3,
                        supportingText = { Text("Aftermath looks for one payment with this description and the monthly amount.") })
                }
            }
        },
        dismissButton = { TextButton(onClick = close, enabled = !busy) { Text("Cancel") } },
        confirmButton = {
            Button(enabled = !busy && name.isNotBlank() && parsed != null && (!autoMatch || (description?.length ?: 0) >= 3),
                onClick = { save(name, requireNotNull(parsed), description) }) { Text("Save bill") }
        }
    )
}

@Composable
internal fun PlannedBillAssignment(vm: FinanceViewModel, entry: Entry) {
    val dashboard by vm.dashboard.collectAsStateWithLifecycle()
    val today = dashboard?.day ?: return
    val bills = dashboard?.plannedBills.orEmpty()
    if (bills.isEmpty() || !entry.isCurrentBillDebit(dashboard?.config?.accountId, today)) return

    val manual = bills.firstOrNull { entry.id in it.manualPaymentIds }
    val automatic = bills.firstOrNull { it.automaticPaymentId == entry.id }
    val busy by vm.busy.collectAsStateWithLifecycle()
    var choosing by rememberSaveable { mutableStateOf(false) }
    val assigned = manual ?: automatic
    if (assigned != null) Metric("Payment for", assigned.bill.name)
    TextButton(onClick = { choosing = true }, enabled = !busy) {
        Text(if (assigned == null) "Use for a planned bill" else "Change assigned bill")
    }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text("Choose a bill for this payment") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    bills.forEach { status ->
                        TextButton(enabled = !busy, onClick = {
                            vm.action(after = { choosing = false }) { vm.ledger.assignPlannedBill(entry.id, status.bill.id) }
                        }) { Text(status.bill.name) }
                    }
                    if (manual != null) TextButton(enabled = !busy, onClick = {
                        vm.action(after = { choosing = false }) { vm.ledger.assignPlannedBill(entry.id, null) }
                    }) { Text("Remove manual assignment") }
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text("Close") } }
        )
    }
}
