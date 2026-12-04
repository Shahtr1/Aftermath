package com.example.aftermath.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.aftermath.AftermathApp
import com.example.aftermath.data.Dashboard
import com.example.aftermath.domain.financialZone
import com.example.aftermath.feature.FinanceViewModel
import com.example.aftermath.ui.theme.Muted
import com.example.aftermath.ui.theme.Line
import com.example.aftermath.widget.FinanceWidgetReceiver
import com.example.aftermath.widget.SpendingHeatWidgetReceiver
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val syncTimeFormat = DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm:ss", Locale.ENGLISH)
    .withZone(financialZone)

private fun syncTime(value: Long): String = syncTimeFormat.format(Instant.ofEpochMilli(value))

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
        FinancialPanel(padding = 0.dp) {
            SettingsLink(FinanceIcon.Account, "Bank accounts", "Choose your spending account") { open("accounts") }
            HorizontalDivider(color = Line)
            SettingsLink(FinanceIcon.Review, "Review Centre",
                if (reviewItems.isEmpty()) "No messages awaiting review" else "${reviewItems.size} awaiting review") { open("review") }
            HorizontalDivider(color = Line)
            SettingsLink(FinanceIcon.Trash, "Recently Deleted", "Review or restore deleted transactions") { open("deleted") }
        }
        FinancialPanel {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                IconTile(FinanceIcon.Refresh)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("SMS inbox", style = MaterialTheme.typography.titleMedium)
                    Text(sync?.status ?: "Waiting for synchronization", color = Muted, style = MaterialTheme.typography.bodyMedium)
                }
                IconAction(FinanceIcon.Refresh, "Synchronize inbox") { vm.sync(true) }
            }
        }
        Section(vm, "settings.sync", "Synchronization details", default = false, icon = FinanceIcon.Info) {
            Metric("Read SMS", if (vm.inbox.canRead()) "Granted" else "Unavailable")
            Metric("Receive SMS", if (vm.inbox.canReceive()) "Granted" else "Unavailable")
            if (!vm.inbox.canRead() || !vm.inbox.canReceive()) {
                TextButton(onClick = grant) { Text("Request SMS access") }
                TextButton(onClick = {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                }) { Text("Open Android app permissions") }
            }
            Metric("Last successful sync", sync?.lastSuccess?.let(::syncTime) ?: "—")
            SyncActivity(vm)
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
        Section(vm, "settings.notifications", "Notification preferences", icon = FinanceIcon.Bell) {
            NotificationSettings(vm, grantNotifications)
        }
        Section(vm, "settings.backup", "Backup and recovery", icon = FinanceIcon.Backup) { BackupSettings(vm) }
        Section(vm, "settings.privacy", "Privacy and security", icon = FinanceIcon.Shield) {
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
        Section(vm, "settings.widgets", "Home screen widgets", icon = FinanceIcon.Widget) {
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
private fun SyncActivity(vm: FinanceViewModel) {
    val app = LocalContext.current.applicationContext as AftermathApp
    val alerts by remember(vm) { vm.ledger.dao.observeLatestSmsAlerts() }
        .collectAsStateWithLifecycle(emptyList())
    val pending by remember(vm) { vm.ledger.dao.observePendingSmsAlertCount() }
        .collectAsStateWithLifecycle(0)
    val widgetRefresh by remember(app) { app.observeWidgetRefreshRequestedAt() }
        .collectAsStateWithLifecycle(null)
    Metric("Pending SMS alerts", pending.toString())
    Metric("Widget refresh requested", widgetRefresh?.let(::syncTime) ?: "—")
    if (alerts.isNotEmpty()) {
        Text("Recent SMS alerts", style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(top = 8.dp))
    }
    alerts.forEach { alert ->
        Column(Modifier.padding(vertical = 4.dp)) {
            Text(syncAlertStatus(alert.status), style = MaterialTheme.typography.bodyMedium)
            Text("Received ${syncTime(alert.receivedAt)}", color = Muted,
                style = MaterialTheme.typography.bodySmall)
            if (alert.updatedAt != alert.receivedAt) {
                Text("Updated ${syncTime(alert.updatedAt)}", color = Muted,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun syncAlertStatus(status: String): String = when (status) {
    "PENDING" -> "Pending"
    "WAITING_FOR_INBOX" -> "Waiting for inbox"
    "BLOCKED_PERMISSION" -> "Waiting for SMS permission"
    "RETRYING" -> "Retry pending"
    "IMPORTED" -> "Imported"
    "DUPLICATE" -> "Already handled"
    "REVIEW" -> "Needs review"
    "IGNORED" -> "Ignored"
    "EXPIRED" -> "Message unavailable"
    else -> "Status unavailable"
}

@Composable
private fun SettingsLink(icon: FinanceIcon, label: String, description: String, open: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).clickable(onClick = open).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        IconTile(icon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            Text(description, color = Muted, style = MaterialTheme.typography.bodySmall)
        }
        AppIcon(FinanceIcon.Right, Modifier.size(16.dp), Muted)
    }
}

@Composable
fun AccountsPage(vm: FinanceViewModel, dashboard: Dashboard?, edit: (Long) -> Unit) {
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    var confirming by remember { mutableStateOf<Long?>(null) }
    Page {
        Button(onClick = { edit(0) }) {
            AppIcon(FinanceIcon.Add, Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
            Text("Add account")
        }
        if (accounts.isEmpty()) Empty("No accounts discovered yet. Grant SMS access or create an account.")
        accounts.forEach { account ->
            val active = dashboard?.config?.accountId == account.id
            FinancialPanel {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconTile(FinanceIcon.Account)
                    Column(Modifier.weight(1f)) {
                        Text(account.name, style = MaterialTheme.typography.titleMedium)
                        Text(if (active) "Spending account" else account.bank,
                            color = if (active) MaterialTheme.colorScheme.secondary else Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    IconAction(FinanceIcon.Edit, "Rename ${account.name}") { edit(account.id) }
                    IconAction(FinanceIcon.Check, "Use ${account.name} for spending", !active) { confirming = account.id }
                }
            }
        }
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
    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp),
        contentPadding = PaddingValues(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (reviews.isEmpty()) item { Empty("No messages awaiting review") }
        reviews.forEach { review ->
            item(key = review.smsId) {
                Section(vm, "review.${review.smsId}", review.reason) {
                    OriginalSms(vm, review.smsId)
                    TextButton(onClick = { correct(review.smsId) }) { Text("Correct and confirm") }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ReviewAction(FinanceIcon.Refresh, "Retry") { vm.action { vm.ingestor.retry(review.smsId) } }
                        ReviewAction(FinanceIcon.Exclude, "Ignore") { vm.action { vm.ledger.ignoreReview(review.smsId, false) } }
                        ReviewAction(FinanceIcon.Trash, "Delete") { purge = review.smsId }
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
private fun ReviewAction(icon: FinanceIcon, label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
        AppIcon(icon, Modifier.size(17.dp))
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
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).toggleable(checked, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, onCheckedChange = null)
    }
}
