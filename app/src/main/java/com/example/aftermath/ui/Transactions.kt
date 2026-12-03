package com.example.aftermath.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.aftermath.core.database.Entry
import com.example.aftermath.data.EntryDraft
import com.example.aftermath.data.EntryFilter
import com.example.aftermath.domain.Direction
import com.example.aftermath.domain.Money
import com.example.aftermath.domain.financialZone
import com.example.aftermath.feature.FinanceViewModel
import com.example.aftermath.ui.theme.AppCredit
import com.example.aftermath.ui.theme.AppDebit
import com.example.aftermath.ui.theme.Muted
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf

@Composable
fun Transactions(vm: FinanceViewModel, deleted: Boolean, open: (Long) -> Unit,
    add: () -> Unit, calendar: () -> Unit, delete: (Set<Long>) -> Unit) {
    val now = YearMonth.from(vm.ledger.today())
    var monthKey by rememberSaveable { mutableStateOf(now.toString()) }
    val month = YearMonth.parse(monthKey)
    var text by rememberSaveable { mutableStateOf("") }
    var query by remember { mutableStateOf(text) }
    LaunchedEffect(text) { delay(220); query = text }
    var range by rememberSaveable { mutableStateOf(!deleted) }
    var account by rememberSaveable { mutableStateOf<Long?>(null) }
    var credit by rememberSaveable { mutableStateOf<Direction?>(null) }
    var inclusion by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var manual by rememberSaveable { mutableStateOf(false) }
    var edited by rememberSaveable { mutableStateOf(false) }
    var min by rememberSaveable { mutableStateOf("") }
    var max by rememberSaveable { mutableStateOf("") }
    var first by rememberSaveable { mutableStateOf("") }
    var last by rememberSaveable { mutableStateOf("") }
    var limit by rememberSaveable { mutableIntStateOf(150) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<Long>()) }
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val applied = listOf(account != null, credit != null, inclusion != null, manual, edited, min.isNotBlank(),
        max.isNotBlank(), first.isNotBlank() || last.isNotBlank(), range).count { it }
    val filter = EntryFilter(query, parseDay(first) ?: month.atDay(1).takeIf { range },
        parseDay(last) ?: month.atEndOfMonth().takeIf { range }, account, credit,
        Money.parse(min), Money.parse(max), inclusion, edited, manual, deleted, limit)
    val entries by remember(filter) { vm.ledger.search(filter) }.collectAsStateWithLifecycle(emptyList())
    val groups = remember(entries) { entries.groupBy(Entry::day) }
    LaunchedEffect(query, range, account, credit, inclusion, manual, edited, min, max, first, last, monthKey) {
        limit = 150
        selected = emptySet()
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp).padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(text, { text = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("Search transactions") },
            singleLine = true, leadingIcon = { AppIcon(FinanceIcon.Search, tint = Muted) },
            trailingIcon = {
                if (text.isNotEmpty()) IconAction(FinanceIcon.Close, "Clear search") { text = "" }
            })
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!deleted && !selecting) {
                Button(onClick = add) {
                    AppIcon(FinanceIcon.Add, Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add transaction")
                }
                Spacer(Modifier.weight(1f))
                IconAction(FinanceIcon.Calendar, "Financial calendar", action = calendar)
            } else {
                Text(if (selecting) "${selected.size} selected" else "Deleted transactions", Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium)
            }
            IconAction(if (selecting) FinanceIcon.Close else FinanceIcon.Select, if (selecting) "Cancel selection" else "Select transactions") {
                selecting = !selecting; selected = emptySet()
            }
        }
        if (selecting) {
            FinancialPanel(padding = 4.dp) { Row(verticalAlignment = Alignment.CenterVertically) {
                if (deleted) IconAction(FinanceIcon.Undo, "Restore selected", selected.isNotEmpty()) {
                    vm.action(after = { selected = emptySet(); selecting = false }) { vm.ledger.setDeleted(selected, false) }
                } else {
                    IconAction(FinanceIcon.Check, "Include selected", selected.isNotEmpty()) { vm.action { vm.ledger.setIncluded(selected, true) } }
                    IconAction(FinanceIcon.Exclude, "Exclude selected", selected.isNotEmpty()) { vm.action { vm.ledger.setIncluded(selected, false) } }
                    IconAction(FinanceIcon.Trash, "Delete selected", selected.isNotEmpty()) {
                        delete(selected); selected = emptySet(); selecting = false
                    }
                }
            } }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                if (!deleted) {
                    FinancialPanel(padding = 4.dp) {
                        MonthControls(month, now) { monthKey = it.toString(); range = true; first = ""; last = "" }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Section(vm, if (deleted) "deleted.filters" else "search.filters", "Search filters", default = false,
                    summary = "$applied active", icon = FinanceIcon.Filter) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(range, { range = !range }, { Text("Selected month") })
                            FilterChip(manual, { manual = !manual }, { Text("Manual") })
                            FilterChip(edited, { edited = !edited }, { Text("Edited") })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(credit == Direction.DEBIT, { credit = if (credit == Direction.DEBIT) null else Direction.DEBIT }, { Text("Debit") })
                            FilterChip(credit == Direction.CREDIT, { credit = if (credit == Direction.CREDIT) null else Direction.CREDIT }, { Text("Credit") })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(inclusion == true, { inclusion = if (inclusion == true) null else true }, { Text("Included") })
                            FilterChip(inclusion == false, { inclusion = if (inclusion == false) null else false }, { Text("Excluded") })
                        }
                        Picker("Account", accounts.associate { it.id to it.name }, account) { account = it }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(min, { min = it }, Modifier.weight(1f), label = { Text("Minimum ₹") }, singleLine = true,
                                isError = min.isNotBlank() && Money.parse(min) == null)
                            OutlinedTextField(max, { max = it }, Modifier.weight(1f), label = { Text("Maximum ₹") }, singleLine = true,
                                isError = max.isNotBlank() && (Money.parse(max) == null || (Money.parse(min) ?: 0L) > (Money.parse(max) ?: 0L)))
                        }
                        OutlinedTextField(first, { first = it; range = false }, label = { Text("From · YYYY-MM-DD") }, singleLine = true,
                            isError = first.isNotBlank() && parseDay(first) == null)
                        OutlinedTextField(last, { last = it; range = false }, label = { Text("Through · YYYY-MM-DD") }, singleLine = true,
                            isError = last.isNotBlank() && parseDay(last) == null)
                        TextButton(onClick = {
                            range = false; account = null; credit = null; inclusion = null; manual = false
                            edited = false; min = ""; max = ""; first = ""; last = ""
                        }) { Text("Clear filters") }
                    }
                }
            }
            if (groups.isEmpty()) item {
                FinancialPanel { Empty(if (deleted) "No deleted transactions found" else "No transactions match this view") }
            }
            groups.forEach { (day, rows) ->
                item(key = day) {
                    val local = LocalDate.ofEpochDay(day)
                    Section(vm, "group.$deleted.$day", local.format(dateFormat), local == vm.ledger.today(),
                        "${rows.size} transactions") {
                        rows.forEach { entry ->
                            EntryRow(entry, selecting, entry.id in selected, {
                                selected = if (entry.id in selected) selected - entry.id else selected + entry.id
                            }) { open(entry.id) }
                        }
                    }
                }
            }
            if (entries.size == limit) item {
                TextButton(onClick = { limit += 150 }) { Text("Load more") }
            }
        }
    }
}

@Composable
fun EntryDetails(vm: FinanceViewModel, id: Long, edit: () -> Unit, delete: () -> Unit, close: () -> Unit) {
    val entry by remember(id) { vm.ledger.dao.watchEntry(id) }.collectAsStateWithLifecycle(null)
    val row = entry ?: return
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    var purge by remember { mutableStateOf(false) }
    Page {
        FinancialPanel {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val credit = row.direction == Direction.CREDIT
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    IconTile(if (credit) FinanceIcon.Credit else FinanceIcon.Debit, if (credit) AppCredit else AppDebit)
                    Text(row.description.ifBlank { if (credit) "Credit" else "Debit" }, style = MaterialTheme.typography.titleMedium)
                }
                Text(Money.display(row.amount), style = MaterialTheme.typography.displaySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (row.deletedAt == null) {
                        OutlinedButton(onClick = edit) { Text("Edit transaction") }
                        TextButton(onClick = delete) { Text("Delete transaction", color = AppDebit) }
                    } else {
                        OutlinedButton(onClick = { vm.action(after = close) { vm.ledger.setDeleted(setOf(id), false) } }) {
                            Text("Restore transaction")
                        }
                        TextButton(onClick = { purge = true }) { Text("Permanently delete transaction", color = AppDebit) }
                    }
                }
            }
        }
        Section(vm, "entry.summary", "Summary", true) {
            Metric("Type", row.direction.name.lowercase().replaceFirstChar { it.uppercase() })
            Metric("Account", accounts.firstOrNull { it.id == row.accountId }?.name ?: "—")
            Metric("Date", LocalDate.ofEpochDay(row.day).format(dateFormat))
            if (row.deletedAt != null) Metric("Deleted", timestamp(row.deletedAt))
        }
        Section(vm, "entry.impact", "Budget impact", true) {
            Metric("Status", when { row.deletedAt != null -> "Deleted"; row.included -> "Included"; else -> "Excluded" })
            if (row.deletedAt == null) TextButton(onClick = {
                vm.action { vm.ledger.setIncluded(setOf(id), !row.included) }
            }) { Text(if (row.included) "Exclude from budget" else "Include in budget") }
            PlannedBillAssignment(vm, row)
        }
        Section(vm, "entry.metadata", "Transaction details") {
            Metric("Source", if (row.smsId == null) "Manual" else "SMS")
            row.occurredAt?.let { Metric("Transaction time", timestamp(it)) }
            row.receivedAt?.let { Metric("Received", timestamp(it)) }
            row.method?.let { Metric("Method", it) }
            row.reference?.let { Metric("Reference", it) }
            row.balance?.let { Metric("Reported balance", Money.display(it)) }
            row.category?.let { Metric("Category", it) }
        }
        row.smsId?.let { smsId ->
            Section(vm, "entry.sms", "Original SMS") { OriginalSms(vm, smsId) }
        }
        Section(vm, "entry.revisions", "Modification history") {
            val revisions by remember(id) { vm.ledger.dao.revisions(id) }.collectAsStateWithLifecycle(emptyList())
            if (revisions.isEmpty()) Empty("No modifications")
            revisions.asReversed().forEach { revision ->
                Metric(revision.action, timestamp(revision.changedAt))
                val previous = remember(revision) { org.json.JSONObject(revision.beforeJson) }
                Text("Previous: ${Money.display(previous.getLong("amount"))} · ${previous.getString("direction").lowercase()}", color = Muted)
            }
            if (row.edited && row.smsId != null && row.deletedAt == null) {
                TextButton(onClick = { vm.action { vm.ledger.resetEntry(id) } }) { Text("Reset parsed values") }
            }
        }
    }
    if (purge) Confirm("Permanently delete?", "This transaction and its archived SMS will be removed from Aftermath.",
        "Permanently delete", { purge = false }) { vm.action(after = close) { vm.ledger.purge(id) } }
}

@Composable
internal fun OriginalSms(vm: FinanceViewModel, id: Long) {
    val sms by produceState<com.example.aftermath.core.database.SmsRecord?>(null, id) { value = vm.ledger.dao.sms(id) }
    sms?.let {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(it.sender, color = Muted, modifier = Modifier.weight(1f))
            CopyText(it.body)
        }
        Text(it.body)
    }
}

@Composable
fun EntryForm(vm: FinanceViewModel, mode: String, id: Long, close: () -> Unit) {
    val entry by remember(mode, id) { if (mode == "edit") vm.ledger.dao.watchEntry(id) else flowOf<Entry?>(null) }
        .collectAsStateWithLifecycle(null)
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val dashboard by vm.dashboard.collectAsStateWithLifecycle()
    val source by produceState<com.example.aftermath.core.database.SmsRecord?>(null, mode, id) {
        if (mode == "review") value = vm.ledger.dao.sms(id)
    }
    if (mode == "edit" && entry == null || mode == "review" && source == null) return
    val initial = remember { entry }
    val initialAmount = initial?.amount?.let { java.math.BigDecimal.valueOf(it, 2) }?.toPlainString().orEmpty()
    val initialDay = initial?.day?.let(LocalDate::ofEpochDay) ?: source?.receivedAt?.let {
        Instant.ofEpochMilli(it).atZone(financialZone).toLocalDate()
    } ?: vm.ledger.today()
    var amount by rememberSaveable { mutableStateOf(initialAmount) }
    var day by rememberSaveable { mutableStateOf(initialDay.toString()) }
    var direction by rememberSaveable { mutableStateOf(initial?.direction ?: Direction.DEBIT) }
    var account by rememberSaveable { mutableStateOf(initial?.accountId ?: dashboard?.config?.accountId) }
    var description by rememberSaveable { mutableStateOf(initial?.description.orEmpty()) }
    var category by rememberSaveable { mutableStateOf(initial?.category.orEmpty()) }
    val resolvedAccount = account ?: dashboard?.config?.accountId ?: accounts.singleOrNull()?.id
    val parsed = Money.parse(amount)?.takeIf { it > 0 }
    val parsedDay = parseDay(day)?.takeIf { it <= vm.ledger.today() }
    val busy by vm.busy.collectAsStateWithLifecycle()
    val dirty = amount != initialAmount || day != initialDay.toString() || description != initial?.description.orEmpty() ||
        category != initial?.category.orEmpty() || direction != (initial?.direction ?: Direction.DEBIT) ||
        (account != null && account != (initial?.accountId ?: dashboard?.config?.accountId))
    FormLayout(when (mode) { "edit" -> "Edit transaction"; "review" -> "Correct message"; else -> "Add transaction" },
        dirty, parsed != null && parsedDay != null && resolvedAccount != null, busy, close, {
            vm.action(after = close) {
                vm.ledger.saveEntry(EntryDraft(requireNotNull(resolvedAccount), requireNotNull(parsed), direction,
                    requireNotNull(parsedDay), description, category.trim().ifBlank { null }),
                    id.takeIf { mode == "edit" }, id.takeIf { mode == "review" }, initial?.modifiedAt)
            }
        }) {
        if (accounts.isEmpty()) Empty("Create an account in Settings before adding transactions.")
        if (mode == "review") Section(vm, "entry.sms", "Original SMS") { OriginalSms(vm, id) }
        OutlinedTextField(amount, { amount = it.take(25) }, Modifier.fillMaxWidth(), label = { Text("Amount in rupees") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), isError = amount.isNotEmpty() && parsed == null,
            singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Direction.entries.forEach { type ->
                FilterChip(direction == type, { direction = type }, { Text(type.name.lowercase().replaceFirstChar { it.uppercase() }) })
            }
        }
        Picker("Account", accounts.associate { it.id to it.name }, resolvedAccount, allowEmpty = false) { account = it }
        OutlinedTextField(day, { day = it.take(10) }, Modifier.fillMaxWidth(), label = { Text("Date · YYYY-MM-DD") },
            isError = parsedDay == null, singleLine = true)
        OutlinedTextField(description, { description = it.take(500) }, Modifier.fillMaxWidth(), label = { Text("Description") })
        OutlinedTextField(category, { category = it.take(80) }, Modifier.fillMaxWidth(), label = { Text("Category") }, singleLine = true)
    }
}

@Composable
internal fun Picker(label: String, options: Map<Long, String>, selected: Long?, allowEmpty: Boolean = true,
    choose: (Long?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = { open = true }, enabled = options.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
            Text("$label · ${options[selected] ?: if (allowEmpty) "All" else "Choose"}", Modifier.weight(1f))
            AppIcon(FinanceIcon.Down, Modifier.size(16.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (allowEmpty) DropdownMenuItem(text = { Text("All accounts") }, onClick = { choose(null); open = false })
            options.forEach { (id, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { choose(id); open = false }) }
        }
    }
}

internal fun parseDay(value: String): LocalDate? = try { LocalDate.parse(value) }
catch (_: java.time.DateTimeException) { null }

internal fun timestamp(value: Long): String = Instant.ofEpochMilli(value).atZone(financialZone)
    .format(DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm", java.util.Locale.ENGLISH))
