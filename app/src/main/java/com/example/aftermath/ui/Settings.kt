package com.example.aftermath.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.aftermath.data.Dashboard
import com.example.aftermath.feature.FinanceViewModel
import com.example.aftermath.ui.theme.Muted
import com.example.aftermath.ui.theme.Line
import com.example.aftermath.widget.FinanceWidgetReceiver
import com.example.aftermath.widget.SpendingHeatWidgetReceiver
import java.time.LocalDate

@Composable
fun SettingsPage(vm: FinanceViewModel, grant: () -> Unit, grantNotifications: () -> Unit,
    authenticate: (() -> Unit) -> Unit, open: (String) -> Unit) {
    val context = LocalContext.current
    val sync by vm.sync.collectAsStateWithLifecycle()
    val oldest by remember { vm.ledger.dao.oldest() }.collectAsStateWithLifecycle(null)
    val activeSms by remember { vm.ledger.dao.activeSmsCount() }.collectAsStateWithLifecycle(0)
    val reviewItems by vm.reviews.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    Page {
        Column {
            SettingsLink("Bank accounts") { open("accounts") }
            HorizontalDivider(color = Line)
            SettingsLink("Review Centre") { open("review") }
            HorizontalDivider(color = Line)
            SettingsLink("Recently Deleted") { open("deleted") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(sync?.status ?: "Waiting for synchronization", Modifier.weight(1f))
            IconAction("↻", "Synchronize inbox") { vm.sync(true) }
        }
        Section(vm, "settings.sync", "Synchronization details", default = false) {
            Metric("Read SMS", if (vm.inbox.canRead()) "Granted" else "Unavailable")
            Metric("Receive SMS", if (vm.inbox.canReceive()) "Granted" else "Unavailable")
            if (!vm.inbox.canRead() || !vm.inbox.canReceive()) {
                TextButton(onClick = grant) { Text("Request SMS access") }
                TextButton(onClick = {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                }) { Text("Open Android app permissions") }
            }
            Metric("Last successful sync", sync?.lastSuccess?.let(::timestamp) ?: "—")
            Metric("Messages scanned", (sync?.scanned ?: 0).toString())
            Metric("Relevant messages identified", ((sync?.imported ?: 0) + (sync?.reviewed ?: 0) + (sync?.duplicates ?: 0)).toString())
            Metric("Transactions imported", (sync?.imported ?: 0).toString())
            Metric("Already handled", (sync?.duplicates ?: 0).toString(),
                "A rescan sees previously imported or reviewed SMS again. This number also includes matched confirmations and known deletions. These messages did not create new transactions.")
            Metric("Messages sent to review", (sync?.reviewed ?: 0).toString())
            Metric("Active SMS transactions", activeSms.toString())
            Metric("Open review items", reviewItems.size.toString())
            Metric("Oldest transaction", oldest?.let { LocalDate.ofEpochDay(it).format(dateFormat) } ?: "—",
                "Reconciliation rereads available inbox records to recover missed processing. Deleted or unavailable inbox history can leave gaps.")
            TextButton(onClick = { open("diagnostics") }) { Text("ICICI format diagnostics") }
        }
        Section(vm, "settings.notifications", "Notification preferences") {
            NotificationSettings(vm, grantNotifications)
        }
        Section(vm, "settings.backup", "Backup and recovery") { BackupSettings(vm) }
        Section(vm, "settings.privacy", "Privacy and security") {
            Toggle("Biometric or device lock", prefs[booleanPreferencesKey("lock")] == true) { value ->
                authenticate { vm.action { vm.preferences.set("lock", value) } }
            }
            if (prefs[booleanPreferencesKey("lock")] == true) {
                val key = androidx.datastore.preferences.core.stringPreferencesKey("lock.delay")
                Picker("Lock after", mapOf(0L to "Immediately", 30L to "30 seconds", 300L to "5 minutes"),
                    prefs[key]?.toLongOrNull() ?: 30L, allowEmpty = false) { seconds ->
                    if (seconds != null) vm.action { vm.preferences.setText(key.name, seconds.toString()) }
                }
            }
            Toggle("Block screenshots", prefs[booleanPreferencesKey("screenshots")] == true) {
                vm.action { vm.preferences.set("screenshots", it) }
            }
            Toggle("Hide amounts on widgets", prefs[booleanPreferencesKey("widget.private")] != false) {
                vm.action { vm.preferences.set("widget.private", it) }
            }
        }
        Section(vm, "settings.widgets", "Home screen widgets") {
            val widgetManager = android.appwidget.AppWidgetManager.getInstance(context)
            if (widgetManager.isRequestPinAppWidgetSupported) {
                TextButton(onClick = {
                    val provider = android.content.ComponentName(context, FinanceWidgetReceiver::class.java)
                    widgetManager.requestPinAppWidget(provider, null, null)
                }) { Text("Add widget to Home screen") }
                TextButton(onClick = {
                    val provider = android.content.ComponentName(context, SpendingHeatWidgetReceiver::class.java)
                    widgetManager.requestPinAppWidget(provider, null, null)
                }) { Text("Add spending heat map widget") }
            } else Empty("Add Aftermath from your launcher widget picker.")
        }
        Metric("Aftermath", "1.0")
    }
}

@Composable
private fun SettingsLink(label: String, open: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = open).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text("›", Modifier.clearAndSetSemantics {}, color = Muted, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
fun AccountsPage(vm: FinanceViewModel, dashboard: Dashboard?, edit: (Long) -> Unit) {
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    var confirming by remember { mutableStateOf<Long?>(null) }
    Page {
        if (accounts.isEmpty()) Empty("No accounts discovered yet. Grant SMS access or create an account.")
        accounts.forEach { account ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(account.name)
                    Text(if (dashboard?.config?.accountId == account.id) "Spending account" else account.bank, color = Muted)
                }
                IconAction("✎", "Rename ${account.name}") { edit(account.id) }
                IconAction("✓", "Use ${account.name} for spending", dashboard?.config?.accountId != account.id) {
                    confirming = account.id
                }
            }
            HorizontalDivider()
        }
        OutlinedButton(onClick = { edit(0) }) { Text("Add account") }
    }
    confirming?.let { id ->
        Confirm("Change spending account?", "This account’s included debits and credits will determine the current and future budget periods. Previous periods keep their existing account.",
            "Use this account", { confirming = null }) { vm.action { vm.ledger.selectAccount(id) } }
    }
}

@Composable
fun AccountForm(vm: FinanceViewModel, id: Long, close: () -> Unit) {
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val initial = accounts.firstOrNull { it.id == id }?.name.orEmpty()
    var input by rememberSaveable { mutableStateOf<String?>(null) }
    val name = input ?: initial
    val busy by vm.busy.collectAsStateWithLifecycle()
    FormLayout(if (id == 0L) "Add account" else "Rename account", name != initial, name.isNotBlank(), busy, close, {
        vm.action(after = close) { vm.ledger.saveAccount(id.takeUnless { it == 0L }, name) }
    }) {
        OutlinedTextField(name, { input = it.take(80) }, Modifier.fillMaxWidth(), label = { Text("Account name") }, singleLine = true)
    }
}

@Composable
fun ReviewPage(vm: FinanceViewModel, correct: (Long) -> Unit) {
    val reviews by vm.reviews.collectAsStateWithLifecycle()
    var purge by remember { mutableStateOf<Long?>(null) }
    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().padding(horizontal = 22.dp)) {
        if (reviews.isEmpty()) item { Empty("No messages awaiting review") }
        reviews.forEach { review ->
            item(key = review.smsId) {
                Section(vm, "review.${review.smsId}", review.reason) {
                    OriginalSms(vm, review.smsId)
                    TextButton(onClick = { correct(review.smsId) }) { Text("Correct and confirm") }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ReviewAction("↻", "Retry") { vm.action { vm.ingestor.retry(review.smsId) } }
                        ReviewAction("⊘", "Ignore") { vm.action { vm.ledger.ignoreReview(review.smsId, false) } }
                        ReviewAction("⌫", "Delete") { purge = review.smsId }
                    }
                }
            }
        }
    }
    purge?.let { id ->
        Confirm("Delete this review record?", "The archived copy will be permanently removed from Aftermath.",
            "Delete record", { purge = null }) { vm.action { vm.ledger.ignoreReview(id, true) } }
    }
}

@Composable
private fun ReviewAction(symbol: String, label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
        Text(symbol, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.width(6.dp))
        Text(label)
    }
}

@Composable
fun DiagnosticsPage(vm: FinanceViewModel) {
    val patterns by vm.diagnosticPatterns.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    Page {
        Text("Inspect redacted ICICI message structures on this device.", color = Muted)
        OutlinedButton(enabled = vm.inbox.canRead() && !busy, onClick = {
            vm.action { vm.diagnosticPatterns.value = vm.diagnostics.inspect() }
        }) { Text(if (busy) "Scanning…" else "Inspect inbox formats") }
        if (patterns?.isEmpty() == true) Empty("No matching financial patterns")
        patterns?.forEach { pattern ->
            Text("${pattern.count} · ${pattern.structure}")
            HorizontalDivider()
        }
    }
}

@Composable
internal fun Toggle(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, change)
    }
}
