package com.example.aftermath.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import com.example.aftermath.core.database.Entry
import com.example.aftermath.data.Dashboard
import com.example.aftermath.domain.*
import com.example.aftermath.feature.FinanceViewModel
import com.example.aftermath.ui.theme.Line
import com.example.aftermath.ui.theme.Muted
import com.example.aftermath.ui.theme.Signal
import com.example.aftermath.ui.theme.AppCredit
import com.example.aftermath.ui.theme.AppDebit
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val tabs = linkedMapOf("home" to ("Home" to FinanceIcon.Home), "transactions" to ("Transactions" to FinanceIcon.Transactions),
    "budget" to ("Budget" to FinanceIcon.Budget), "insights" to ("Insights" to FinanceIcon.Insights))
internal val dateFormat = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy", java.util.Locale.ENGLISH)
internal val monthFormat = DateTimeFormatter.ofPattern("MMMM yyyy", java.util.Locale.ENGLISH)

@Composable
fun FinanceNavigation(vm: FinanceViewModel, grantSms: () -> Unit,
    grantNotifications: () -> Unit, authenticate: (() -> Unit) -> Unit,
    widgetRoute: String?, onWidgetOpened: () -> Unit) {
    val nav = rememberNavController()
    val back by nav.currentBackStackEntryAsState()
    val route = back?.destination?.route ?: "home"
    val dashboard by vm.dashboard.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val error by vm.error.collectAsStateWithLifecycle()
    val openEntry = { id: Long -> nav.navigate("entry/$id") }
    val delete = { ids: Set<Long> ->
        vm.action(after = {
            scope.launch {
                if (snackbar.showSnackbar("Moved to Recently Deleted", "Undo", duration = SnackbarDuration.Long) ==
                    SnackbarResult.ActionPerformed) vm.action { vm.ledger.setDeleted(ids, false) }
            }
        }) { vm.ledger.setDeleted(ids, true) }
    }
    LaunchedEffect(widgetRoute) {
        widgetRoute?.let { destination ->
            nav.navigate(destination) {
                popUpTo("home") { inclusive = destination == "home" }
            }
            onWidgetOpened()
        }
    }
    LaunchedEffect(error) {
        error?.let { snackbar.showSnackbar(it); vm.error.value = null }
    }
    LaunchedEffect(Unit) {
        while (true) {
            val now = java.time.ZonedDateTime.now(financialZone)
            val midnight = now.toLocalDate().plusDays(1).atStartOfDay(financialZone)
            delay(java.time.Duration.between(now, midnight).toMillis().coerceIn(1_000, 60_000))
            if (vm.ledger.today() != dashboard?.day) vm.refresh()
        }
    }
    Scaffold(contentWindowInsets = WindowInsets.safeDrawing, containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (!route.startsWith("form") && !route.startsWith("budgetEdit") && !route.startsWith("accountEdit")) {
                val title = if (route == "home") "Aftermath" else tabs[route]?.first ?: when (route.substringBefore('/').substringBefore('?')) {
                    "entry" -> "Transaction"
                    "settings" -> "Settings"
                    "review" -> "Review Centre"
                    "deleted" -> "Recently deleted"
                    "calendar" -> "Calendar"
                    "accounts" -> "Bank accounts"
                    else -> "SMS diagnostics"
                }
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column {
                        Row(Modifier.statusBarsPadding().fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 18.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (route !in tabs) IconAction(FinanceIcon.Back, "Back") { nav.popBackStack() }
                            Box(Modifier.weight(1f)) { PageHeading(title) }
                            if (route in tabs) IconAction(FinanceIcon.Settings, "Settings") { nav.navigate("settings") }
                        }
                        HorizontalDivider(color = Line)
                    }
                }
            }
        },
        bottomBar = {
            if (route in tabs) Column {
                HorizontalDivider(color = Line)
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                    tabs.forEach { (key, info) ->
                        NavigationBarItem(selected = route == key, onClick = {
                            nav.navigate(key) {
                                popUpTo("home") { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }, icon = { AppIcon(info.second, Modifier.size(22.dp)) }, label = { Text(info.first) })
                    }
                }
            }
        }) { padding ->
        NavHost(nav, "home", Modifier.padding(padding)) {
            composable("home") {
                Home(vm, dashboard, grantSms, openEntry, { nav.navigate("accounts") },
                    { nav.navigate("budgetEdit/${YearMonth.from(vm.ledger.today())}") }, { nav.navigate("review") })
            }
            composable("transactions") {
                Transactions(vm, false, openEntry, { nav.navigate("form/new/0") }, { nav.navigate("calendar") }, delete)
            }
            composable("deleted") { Transactions(vm, true, openEntry, {}, {}, delete) }
            composable("budget") {
                BudgetPage(vm, dashboard, openEntry, { nav.navigate("accounts") }) { nav.navigate("budgetEdit/$it") }
            }
            composable("insights") { InsightsPage(vm, dashboard) }
            composable("calendar?month={month}", arguments = listOf(navArgument("month") {
                type = NavType.StringType
                nullable = true
                defaultValue = null
            })) { entry ->
                val month = entry.arguments?.getString("month")?.let(YearMonth::parse)
                CalendarPage(vm, openEntry, month)
            }
            composable("settings") { SettingsPage(vm, grantSms, grantNotifications, authenticate) { nav.navigate(it) } }
            composable("accounts") { AccountsPage(vm, dashboard) { nav.navigate("accountEdit/$it") } }
            composable("diagnostics") { DiagnosticsPage(vm) }
            composable("review") { ReviewPage(vm) { nav.navigate("form/review/$it") } }
            composable("entry/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                val id = requireNotNull(entry.arguments).getLong("id")
                EntryDetails(vm, id, { nav.navigate("form/edit/$id") }, { delete(setOf(id)); nav.popBackStack() },
                    { nav.popBackStack() })
            }
            composable("form/{mode}/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                val args = requireNotNull(entry.arguments)
                EntryForm(vm, args.getString("mode").orEmpty(), args.getLong("id"), { nav.popBackStack() })
            }
            composable("budgetEdit/{month}") {
                val month = YearMonth.parse(requireNotNull(it.arguments?.getString("month")))
                BudgetForm(vm, month, dashboard, { nav.popBackStack() })
            }
            composable("accountEdit/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                AccountForm(vm, requireNotNull(it.arguments).getLong("id")) { nav.popBackStack() }
            }
        }
    }
}

@Composable
internal fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
private fun Home(vm: FinanceViewModel, dashboard: Dashboard?, grant: () -> Unit, open: (Long) -> Unit,
    accounts: () -> Unit, budget: () -> Unit, review: () -> Unit) {
    val sync by vm.sync.collectAsStateWithLifecycle()
    Page {
        val amount = dashboard?.allowance
        AllowancePanel(dashboard?.day ?: vm.ledger.today(), amount)
        if (!vm.inbox.canRead() || !vm.inbox.canReceive()) {
            FinancialPanel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    IconTile(FinanceIcon.Review)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Import transactions", style = MaterialTheme.typography.titleMedium)
                        Text("Allow SMS access to automatically import ICICI transactions.", color = Muted,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
                OutlinedButton(onClick = grant, modifier = Modifier.padding(top = 8.dp)) { Text("Allow SMS access") }
            }
        }
        if (sync?.status == "Scanning inbox") Text("Importing SMS · ${sync?.scanned} scanned", color = Muted)
        if (sync?.status?.startsWith("Synchronization failed") == true) Text(requireNotNull(sync?.status), color = Signal)
        if ((dashboard?.reviewCount ?: 0) > 0) TextButton(onClick = review) {
            Text("${dashboard?.reviewCount} to review · allowance may be incomplete", color = Signal)
        }
        Section(vm, "home.budget", "Monthly budget", true, amount?.remaining?.let(Money::display), FinanceIcon.Budget) {
            when {
                dashboard == null -> Empty("Loading budget")
                dashboard.config.accountId == null -> OutlinedButton(onClick = accounts) { Text("Choose spending account") }
                amount == null -> OutlinedButton(onClick = budget) { Text("Set monthly budget") }
                else -> {
                    Metric("Remaining", Money.display(amount.remaining),
                        "Configured monthly budget plus included credits, less included debits.")
                    if (amount.bills.reserved.signum() > 0) Metric("Reserved for bills", Money.display(amount.bills.reserved))
                    Metric("Debits", Money.display(amount.debits)); Metric("Credits", Money.display(amount.credits))
                    BudgetEngine.health(dashboard.period?.amount, amount, dashboard.day)?.let { health ->
                        Metric("Budget pace", health.pace.displayLabel)
                        if (health.pace == BudgetPace.CAUTION && health.consumedPercent != null) {
                            Text("${health.consumedPercent}% of ${if (health.usesPlannedBills) "your everyday budget" else "your budget"} used · ${health.elapsedPercent}% of the month elapsed",
                                color = Muted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        Section(vm, "home.recent", "Recent transactions", true, icon = FinanceIcon.Transactions) {
            if (dashboard?.recent.isNullOrEmpty()) Empty("No transactions found")
            dashboard?.recent?.forEach { EntryRow(it) { open(it.id) } }
        }
    }
}

private val BudgetPace.displayLabel: String
    get() = when (this) {
        BudgetPace.ON_TRACK -> "On track"
        BudgetPace.CAUTION -> "Above pace"
        BudgetPace.BILLS_UNFUNDED -> "Bills underfunded"
        BudgetPace.EXHAUSTED -> "Budget exhausted"
        BudgetPace.OVERSPENDING -> "Overspending"
    }

@Composable
internal fun AllowancePanel(day: LocalDate, allowance: Allowance?) {
    val indicator = BudgetEngine.dailyAllowanceIndicator(allowance)
    val colors = MaterialTheme.colorScheme
    val warning = indicator.warning != null
    val gradientStart = if (warning) colors.errorContainer else colors.secondaryContainer
    val dateColor = if (warning) colors.onErrorContainer else colors.onSecondaryContainer
    val gradient = Brush.verticalGradient(listOf(gradientStart, colors.surface))
    Surface(shape = MaterialTheme.shapes.extraLarge, border = BorderStroke(1.dp, Line), color = colors.surface) {
        Column(Modifier.fillMaxWidth().background(gradient).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(day.format(dateFormat), color = dateColor,
                        style = MaterialTheme.typography.labelMedium)
                    Text("Available to spend today", style = MaterialTheme.typography.titleLarge)
                }
                var info by remember { mutableStateOf(false) }
                IconAction(FinanceIcon.Info, "About today’s allowance") { info = true }
                if (info) AlertDialog(onDismissRequest = { info = false }, title = { Text("Today’s allowance") },
                    text = { Text("Aftermath takes the budget left after reserving for unpaid planned bills, divides it across the remaining days, and subtracts today’s everyday spending. The dots show how much of today’s allowance is still available.") },
                    confirmButton = { TextButton(onClick = { info = false }) { Text("Close") } })
            }
            AllowanceGauge(allowance, indicator)
            if (allowance != null) {
                HorizontalDivider(Modifier.padding(top = 12.dp, bottom = 4.dp), color = Line)
                Metric("Tomorrow’s estimate", allowance.tomorrow?.let(Money::display) ?: "—")
                if (allowance.remainingToday.signum() < 0) {
                    Text("Today’s deficit ${Money.display(allowance.remainingToday)}", color = Signal,
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
internal fun EntryRow(entry: Entry, select: Boolean = false, selected: Boolean = false,
    toggle: () -> Unit = {}, open: () -> Unit) {
    val credit = entry.direction == Direction.CREDIT
    val tint = if (credit) AppCredit else AppDebit
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClick = if (select) toggle else open)
        .padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (select) Checkbox(selected, onCheckedChange = { toggle() })
        else IconTile(if (credit) FinanceIcon.Credit else FinanceIcon.Debit, tint)
        Column(Modifier.weight(1f)) {
            Text(entry.description.ifBlank { if (credit) "Credit" else "Debit" },
                style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(LocalDate.ofEpochDay(entry.day).format(dateFormat), entry.method,
                if (!entry.included) "Excluded" else null).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = Muted)
        }
        Text((if (credit) "+" else "−") + Money.display(entry.amount), Modifier.widthIn(max = 120.dp),
            color = if (credit) tint else MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.End,
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
    }
    HorizontalDivider(color = Line)
}

@Composable
internal fun CopyText(text: String) {
    val context = LocalContext.current
    IconAction(FinanceIcon.Copy, "Copy original SMS") {
        val clip = ClipData.newPlainText("Original SMS", text)
        clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }
}

@Composable
internal fun MonthControls(month: YearMonth, now: YearMonth, change: (YearMonth) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconAction(FinanceIcon.Left, "Previous month") { change(month.minusMonths(1)) }
        Text(month.format(monthFormat), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        IconAction(FinanceIcon.Right, "Next month", month < now) { change(month.plusMonths(1)) }
        if (month != now) IconAction(FinanceIcon.Refresh, "Current month") { change(now) }
    }
}
