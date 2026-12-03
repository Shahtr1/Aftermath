package com.example.aftermath.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.example.aftermath.data.PlannedBillStatus
import com.example.aftermath.domain.Money
import com.example.aftermath.domain.RecurringCharge
import com.example.aftermath.ui.theme.Line
import com.example.aftermath.ui.theme.Muted
import com.example.aftermath.ui.theme.Signal
import java.math.BigInteger
import java.math.MathContext
import java.time.YearMonth

@Composable
internal fun MonthlyBillsOverview(month: YearMonth, statuses: List<PlannedBillStatus>, everydayRemaining: BigInteger?,
                                  add: () -> Unit, payments: () -> Unit, open: (Long) -> Unit) {
    FinancialPanel {
        Column(verticalArrangement = Arrangement.spacedBy(13.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Planned monthly bills", style = MaterialTheme.typography.titleLarge)
                Text(month.format(monthFormat), color = Muted, style = MaterialTheme.typography.bodyMedium)
            }
            if (statuses.isEmpty()) {
                Text("Add rent, utilities, or subscriptions. Aftermath sets aside money for them from your budget.",
                    color = Muted, style = MaterialTheme.typography.bodyMedium)
            } else {
                val paid = statuses.fold(BigInteger.ZERO) { sum, status -> sum + status.paid }
                val reserved = statuses.fold(BigInteger.ZERO) { sum, status -> sum + status.reserved }
                val planned = statuses.fold(BigInteger.ZERO) { sum, status -> sum + status.bill.amount.toBigInteger() }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    BillSummaryValue("Paid this month", paid, Modifier.weight(1f))
                    BillSummaryValue("Still to pay", reserved, Modifier.weight(1f))
                }
                val progress = (planned - reserved).toBigDecimal().divide(planned.toBigDecimal(), MathContext.DECIMAL64).toFloat()
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(5.dp),
                    color = PaidBill, trackColor = Line)
                if (everydayRemaining != null) {
                    Metric("Left for everyday spending", Money.display(everydayRemaining.max(BigInteger.ZERO)))
                }
                if (reserved.signum() > 0 && everydayRemaining != null && everydayRemaining.signum() < 0) {
                    Text("${Money.display(minOf(reserved, -everydayRemaining))} more needed for bills",
                        style = MaterialTheme.typography.bodyMedium, color = Signal)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Button(onClick = add, modifier = Modifier.fillMaxWidth()) { Text("Add a monthly bill") }
                OutlinedButton(onClick = payments, modifier = Modifier.fillMaxWidth()) { Text("Payments this month") }
            }
            if (statuses.isNotEmpty()) {
                Column {
                    statuses.sortedBy { it.reserved.signum() == 0 }.forEach { status ->
                        HorizontalDivider(color = Line)
                        PlannedBillRow(status) { open(status.bill.id) }
                    }
                }
            }
        }
    }
}

private val PaidBill = Color(0xFFB4D6BD)

@Composable
private fun BillSummaryValue(label: String, amount: BigInteger, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = Muted, style = MaterialTheme.typography.bodyMedium)
        Text(Money.display(amount), style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"))
    }
}

@Composable
private fun PlannedBillRow(status: PlannedBillStatus, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = open).heightIn(min = 64.dp).padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(status.bill.name, style = MaterialTheme.typography.titleMedium)
            val paid = status.reserved.signum() == 0
            val label = when {
                paid -> "Paid"
                status.paid.signum() > 0 -> "Partly paid · ${Money.display(status.reserved)} left"
                else -> "To pay"
            }
            Text(label, color = if (paid) PaidBill else Muted, style = MaterialTheme.typography.bodySmall)
        }
        Text(Money.display(status.bill.amount), style = MaterialTheme.typography.titleMedium)
        Text("›", Modifier.clearAndSetSemantics {}, color = Muted, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
internal fun AddBillOptions(close: () -> Unit, fromPayment: () -> Unit, manually: () -> Unit,
                            suggestions: List<RecurringCharge> = emptyList(), useSuggestion: (RecurringCharge) -> Unit = {}) {
    AlertDialog(onDismissRequest = close, title = { Text("Add a monthly bill") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BillOption("Use a payment", "Choose a payment you’ve made this month.", fromPayment)
            BillOption("Enter bill details", "Set aside money for a bill you’ll pay later.", manually)
            if (suggestions.isNotEmpty()) {
                Text("Suggested from past payments", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleMedium)
                suggestions.forEach { charge ->
                    BillOption(charge.description, Money.display(charge.amount)) { useSuggestion(charge) }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = close) { Text("Cancel") } })
}

@Composable
private fun BillOption(title: String, subtitle: String, action: () -> Unit) {
    Surface(onClick = action, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, Line)) {
        Row(Modifier.padding(13.dp), horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, color = Muted, style = MaterialTheme.typography.bodySmall)
            }
            Text("›", Modifier.clearAndSetSemantics {}, color = Muted, style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
internal fun BillDetails(status: PlannedBillStatus, busy: Boolean, close: () -> Unit, findPayment: () -> Unit,
                         payments: () -> Unit, edit: () -> Unit, remove: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(status.bill.name) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Metric("Monthly amount", Money.display(status.bill.amount))
            Metric("Paid this month", Money.display(status.paid))
            Metric("Still to pay", Money.display(status.reserved))
            if (status.reserved.signum() > 0) {
                TextButton(onClick = findPayment, enabled = !busy) { Text("Find a payment for this bill") }
            }
            if (status.paid.signum() > 0) {
                TextButton(onClick = payments) { Text("See payments for this bill") }
            }
            HorizontalDivider(color = Line)
            TextButton(onClick = edit, enabled = !busy) { Text("Edit bill") }
            TextButton(onClick = remove, enabled = !busy) { Text("Remove bill", color = Signal) }
        }
    }, confirmButton = { TextButton(onClick = close) { Text("Close") } })
}
