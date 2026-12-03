package com.example.aftermath.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.booleanPreferencesKey
import com.example.aftermath.domain.Allowance
import com.example.aftermath.domain.BudgetEngine
import com.example.aftermath.domain.DailyAllowanceIndicator
import com.example.aftermath.domain.DailyAllowanceWarning
import com.example.aftermath.domain.Money
import com.example.aftermath.feature.FinanceViewModel
import com.example.aftermath.ui.theme.Line
import com.example.aftermath.ui.theme.Muted
import com.example.aftermath.ui.theme.Signal
import com.example.aftermath.ui.theme.SignalTrack

@Composable
internal fun FinancialPanel(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, Line)
    ) {
        Column(Modifier.padding(16.dp), content = content)
    }
}

@Composable
internal fun AllowanceGauge(allowance: Allowance?) {
    val indicator = BudgetEngine.dailyAllowanceIndicator(allowance)
    val active = if (indicator.warning == null) MaterialTheme.colorScheme.onSurface else Signal
    val inactive = if (indicator.warning == null) MaterialTheme.colorScheme.outline else SignalTrack
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        BoxWithConstraints(Modifier.widthIn(max = 420.dp).fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().height((maxWidth * .48f).coerceAtLeast(132.dp))) {
                Canvas(Modifier.matchParentSize()) {
                    val bottom = size.height - 7.dp.toPx()
                    val radius = minOf(size.width * .42f, bottom - 7.dp.toPx())
                    val dotRadius = minOf(2.1.dp.toPx(), radius * .021f)
                    val intervals = DailyAllowanceIndicator.DOT_COUNT - 1
                    for (index in 0..intervals) {
                        val angle = Math.PI + Math.PI * index / intervals
                        drawCircle(
                            color = if (index < indicator.filledDots) active else inactive,
                            radius = dotRadius,
                            center = Offset(size.width / 2 + radius * kotlin.math.cos(angle).toFloat(),
                                bottom + radius * kotlin.math.sin(angle).toFloat())
                        )
                    }
                }
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth(.76f).padding(bottom = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    BasicText(
                        allowance?.availableToday?.let(Money::display) ?: "—",
                        modifier = Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.displayLarge.copy(color = active, textAlign = TextAlign.Center),
                        maxLines = 1,
                        autoSize = TextAutoSize.StepBased(minFontSize = 16.sp, maxFontSize = 43.sp)
                    )
                    allowance?.let {
                        Text("${Money.display(it.everydayDebitsToday)} spent today", color = Muted,
                            style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
    indicator.warning?.let { warning ->
        Text(warning.label, Modifier.fillMaxWidth().padding(top = 8.dp), color = Signal,
            style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

internal val DailyAllowanceWarning.label: String
    get() = when (this) {
        DailyAllowanceWarning.LOW -> "Daily allowance is running low"
        DailyAllowanceWarning.EXHAUSTED -> "No daily allowance left"
    }

@Composable
fun PageHeading(title: String) {
    val text = title.uppercase(java.util.Locale.ROOT)
    Canvas(Modifier.fillMaxWidth().height(28.dp).semantics { contentDescription = title; heading() }) {
        val pitch = minOf(size.height / 7, size.width / (text.length * 6).coerceAtLeast(1))
        text.forEachIndexed { index, char ->
            (dots[char] ?: dots.getValue(' ')).forEachIndexed { row, bits ->
                for (column in 0..4) if (bits and (1 shl (4 - column)) != 0) {
                    drawCircle(Color(0xFFF4F4F4), pitch * .32f,
                        Offset((index * 6 + column + .5f) * pitch, (row + .5f) * pitch))
                }
            }
        }
    }
}

private val dots = mapOf(
    ' ' to listOf(0), 'A' to listOf(14,17,17,31,17,17,17), 'B' to listOf(30,17,17,30,17,17,30),
    'C' to listOf(14,17,16,16,16,17,14), 'D' to listOf(30,17,17,17,17,17,30),
    'E' to listOf(31,16,16,30,16,16,31), 'F' to listOf(31,16,16,30,16,16,16),
    'G' to listOf(14,17,16,23,17,17,14), 'H' to listOf(17,17,17,31,17,17,17),
    'I' to listOf(31,4,4,4,4,4,31), 'J' to listOf(7,2,2,2,18,18,12),
    'K' to listOf(17,18,20,24,20,18,17), 'L' to listOf(16,16,16,16,16,16,31),
    'M' to listOf(17,27,21,17,17,17,17), 'N' to listOf(17,25,21,19,17,17,17),
    'O' to listOf(14,17,17,17,17,17,14), 'P' to listOf(30,17,17,30,16,16,16),
    'Q' to listOf(14,17,17,17,21,18,13), 'R' to listOf(30,17,17,30,20,18,17),
    'S' to listOf(15,16,16,14,1,1,30), 'T' to listOf(31,4,4,4,4,4,4),
    'U' to listOf(17,17,17,17,17,17,14), 'V' to listOf(17,17,17,17,17,10,4),
    'W' to listOf(17,17,17,17,21,27,17), 'X' to listOf(17,17,10,4,10,17,17),
    'Y' to listOf(17,17,10,4,4,4,4), 'Z' to listOf(31,1,2,4,8,16,31)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IconAction(symbol: String, label: String, enabled: Boolean = true, action: () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState()
    ) {
        IconButton(onClick = action, enabled = enabled, modifier = Modifier.semantics { contentDescription = label }) {
            Text(symbol, Modifier.clearAndSetSemantics {}, fontSize = 23.sp)
        }
    }
}

@Composable
fun Section(vm: FinanceViewModel, key: String, title: String, default: Boolean = false,
    summary: String? = null, content: @Composable () -> Unit) {
    val preferences by vm.prefs.collectAsState()
    val open = preferences[booleanPreferencesKey("section.$key")] ?: default
    var local by remember(key) { mutableStateOf<Boolean?>(null) }
    val shown = local ?: open
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp)
            .semantics { stateDescription = if (shown) "Expanded" else "Collapsed" }
            .clickable {
                local = !shown
                vm.setSectionExpanded(key, !shown)
            }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (summary != null && !shown) Text(summary, color = Muted, style = MaterialTheme.typography.bodySmall)
            }
            Text(if (shown) "⌃" else "⌄", color = Muted, fontSize = 23.sp,
                modifier = Modifier.clearAndSetSemantics {})
        }
        AnimatedVisibility(shown) { Column(Modifier.padding(bottom = 12.dp), content = { content() }) }
        HorizontalDivider(color = Line)
    }
}

@Composable
fun Metric(label: String, amount: String, help: String? = null) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 36.dp)) {
        Text(label, Modifier.weight(1f), color = Muted)
        if (help != null) IconAction("?", "About $label") { open = true }
        Text(amount, fontWeight = FontWeight.Medium,
            style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"))
    }
    if (open && help != null) AlertDialog(onDismissRequest = { open = false }, title = { Text(label) },
        text = { Text(help) }, confirmButton = { TextButton(onClick = { open = false }) { Text("Close") } })
}

@Composable
fun Confirm(title: String, message: String, label: String, close: () -> Unit, accept: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = { Text(message) },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
        confirmButton = { Button(onClick = { close(); accept() }) { Text(label) } })
}

@Composable
fun FormLayout(title: String, dirty: Boolean, enabled: Boolean, busy: Boolean, close: () -> Unit,
    save: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    var discard by remember { mutableStateOf(false) }
    val cancel = { if (!busy) { if (dirty) discard = true else close() } }
    BackHandler(onBack = cancel)
    Scaffold(modifier = Modifier.fillMaxSize().imePadding(), bottomBar = {
        Surface {
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween) {
                IconAction("×", "Cancel", !busy, cancel)
                IconAction("✓", "Save", enabled && !busy, save)
            }
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            PageHeading(title)
            content()
        }
    }
    if (discard) Confirm("Discard changes?", "Your edits will be lost.", "Discard", { discard = false }, close)
}

@Composable
fun Empty(message: String) {
    Text(message, color = Muted, modifier = Modifier.padding(vertical = 16.dp))
}
