package com.example.aftermath.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.booleanPreferencesKey
import com.example.aftermath.R
import com.example.aftermath.domain.Allowance
import com.example.aftermath.domain.DailyAllowanceIndicator
import com.example.aftermath.domain.DailyAllowanceWarning
import com.example.aftermath.domain.Money
import com.example.aftermath.feature.FinanceViewModel
import com.example.aftermath.ui.theme.Line
import com.example.aftermath.ui.theme.Muted
import com.example.aftermath.ui.theme.Signal
import com.example.aftermath.ui.theme.SignalTrack
import java.io.File

@Composable
internal fun FinancialPanel(padding: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, Line)
    ) {
        Column(Modifier.padding(padding), content = content)
    }
}

@Composable
internal fun AllowanceGauge(allowance: Allowance?, indicator: DailyAllowanceIndicator) {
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

private val pageHeadingFont by lazy {
    val nothingFont = File("/system/fonts/Ndot-57.otf")
    val systemFamily = if (nothingFont.isFile) runCatching { FontFamily(Font(nothingFont)) }.getOrNull() else null
    systemFamily ?: FontFamily(Font(R.font.doto, variationSettings = FontVariation.Settings(
        FontVariation.weight(600), FontVariation.Setting("ROND", 100f)
    )))
}

@Composable
internal fun PageHeading(title: String) {
    Text(title, modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium,
        fontFamily = pageHeadingFont, fontWeight = FontWeight.Normal)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun IconAction(icon: FinanceIcon, label: String, enabled: Boolean = true, action: () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState()
    ) {
        IconButton(onClick = action, enabled = enabled, modifier = Modifier.semantics { contentDescription = label }) {
            AppIcon(icon)
        }
    }
}

@Composable
internal fun Section(vm: FinanceViewModel, key: String, title: String, default: Boolean = false,
    summary: String? = null, icon: FinanceIcon? = null, content: @Composable () -> Unit) {
    val preferences by vm.prefs.collectAsState()
    val open = preferences[booleanPreferencesKey("section.$key")] ?: default
    var local by remember(key) { mutableStateOf<Boolean?>(null) }
    val shown = local ?: open
    FinancialPanel(padding = 0.dp) {
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp)
            .semantics { stateDescription = if (shown) "Expanded" else "Collapsed" }
            .clickable {
                local = !shown
                vm.setSectionExpanded(key, !shown)
            }.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (icon != null) IconTile(icon)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (summary != null && !shown) Text(summary, color = Muted, style = MaterialTheme.typography.bodySmall)
            }
            AppIcon(if (shown) FinanceIcon.Up else FinanceIcon.Down, Modifier.size(18.dp), Muted)
        }
        AnimatedVisibility(shown) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 12.dp)) {
                HorizontalDivider(Modifier.padding(bottom = 7.dp), color = Line)
                content()
            }
        }
    }
}

@Composable
fun Metric(label: String, amount: String, help: String? = null) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 38.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f), color = Muted, style = MaterialTheme.typography.bodyMedium)
        Row(
            modifier = Modifier.weight(if (help == null) .82f else 1f),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (help != null) IconAction(FinanceIcon.Info, "About $label") { open = true }
            Text(amount, fontWeight = FontWeight.Medium, textAlign = TextAlign.End,
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
        }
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
        Surface(color = MaterialTheme.colorScheme.surface) {
            Column {
                HorizontalDivider(color = Line)
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = cancel, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    Button(onClick = save, enabled = enabled && !busy, modifier = Modifier.weight(1f)) {
                        AppIcon(FinanceIcon.Check, Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save")
                    }
                }
            }
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            PageHeading(title)
            FinancialPanel {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
            }
        }
    }
    if (discard) Confirm("Discard changes?", "Your edits will be lost.", "Discard", { discard = false }, close)
}

@Composable
fun Empty(message: String) {
    Text(message, color = Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 14.dp))
}
