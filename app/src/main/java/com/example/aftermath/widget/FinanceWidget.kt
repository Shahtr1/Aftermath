package com.example.aftermath.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.core.graphics.createBitmap
import androidx.glance.*
import androidx.glance.action.actionParametersOf
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.*
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.layout.*
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.example.aftermath.AftermathApp
import com.example.aftermath.R
import com.example.aftermath.domain.Allowance
import com.example.aftermath.domain.BudgetEngine
import com.example.aftermath.domain.BudgetHealth
import com.example.aftermath.domain.BudgetPace
import com.example.aftermath.domain.DailyAllowanceIndicator
import com.example.aftermath.domain.Money
import com.example.aftermath.ui.label
import com.example.aftermath.ui.theme.Line
import com.example.aftermath.ui.theme.Muted
import com.example.aftermath.ui.theme.Signal
import com.example.aftermath.ui.theme.SignalTrack
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

private val healthPageKey = booleanPreferencesKey("showBudgetHealth")
private val privacyKey = booleanPreferencesKey("private")
class FinanceWidget : GlanceAppWidget() {
    override val stateDefinition = PreferencesGlanceStateDefinition
    override val sizeMode = SizeMode.Exact

    @OptIn(ExperimentalCoroutinesApi::class)
    override suspend fun provideGlance(context: Context, id: GlanceId): Unit = coroutineScope {
        val app = context.applicationContext as AftermathApp
        // Share the initial query and subsequent updates across all launcher sizes in this session.
        val dashboards = app.observeWidgetDate().flatMapLatest { app.ledger.observeDashboard() }.stateIn(this)
        val privacySetting = app.observeWidgetPrivacy()
        val initialPrivacy = privacySetting.first()
        provideContent {
            val dashboard by dashboards.collectAsState()
            val hideByDefault by privacySetting.collectAsState(initialPrivacy)
            val prefs = currentState<Preferences>()
            val health = remember(dashboard) {
                BudgetEngine.health(dashboard.period?.amount, dashboard.allowance, dashboard.day)
            }
            FinanceContent(dashboard.allowance, health,
                showHealth = prefs[healthPageKey] == true, hideByDefault = hideByDefault, hideAmounts = prefs[privacyKey] == true)
        }
    }

    @Composable
    internal fun FinanceContent(allowance: Allowance?, health: BudgetHealth?, showHealth: Boolean,
                                hideByDefault: Boolean, hideAmounts: Boolean) {
        val private = hideByDefault || hideAmounts
        val size = LocalSize.current
        val compact = size.height < 105.dp
        val openPage = openWidgetPage(LocalContext.current, if (showHealth) "budget" else "home")
        Column(GlanceModifier.fillMaxSize().background(WidgetBackground).clickable(openPage)
            .padding(if (compact) 8.dp else 10.dp)) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val title = when {
                    showHealth -> "Budget health"
                    size.width < 154.dp && !hideByDefault -> "Allowance"
                    else -> "Daily allowance"
                }
                Text(title, modifier = GlanceModifier.defaultWeight(),
                    style = TextStyle(color = ColorProvider(WidgetForeground), fontSize = 12.sp,
                        fontWeight = FontWeight.Medium), maxLines = 1)
                if (!showHealth && !hideByDefault) {
                    WidgetIconButton(if (private) R.drawable.ic_widget_eye_off else R.drawable.ic_widget_eye,
                        if (private) "Show amounts" else "Hide amounts", actionRunCallback<ToggleWidgetPrivacy>())
                }
                WidgetIconButton(R.drawable.ic_widget_chevron_right,
                    if (showHealth) "Show daily allowance" else "Show budget health",
                    actionRunCallback<AdvanceWidget>(actionParametersOf(AdvanceWidget.showHealth to !showHealth)))
            }
            Box(GlanceModifier.fillMaxWidth().defaultWeight(), contentAlignment = Alignment.Center) {
                if (showHealth) BudgetHealthContent(health)
                else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    DailyAllowanceContent(allowance, private, compact)
                }
            }
        }
    }

    @Composable
    private fun DailyAllowanceContent(allowance: Allowance?, private: Boolean, compact: Boolean) {
        val indicator = BudgetEngine.dailyAllowanceIndicator(allowance)
        val warning = indicator.warning
        val color = if (warning == null) WidgetForeground else Signal
        val size = LocalSize.current
        val placeholder = "••••"
        val amount = if (private) placeholder else allowance?.availableToday?.let(Money::display) ?: "—"
        val amountSize = when {
            compact -> 16
            amount.length > 13 -> 16
            size.width < 170.dp -> 19
            else -> 25
        }
        val readout: @Composable () -> Unit = {
            Column(GlanceModifier.fillMaxWidth().padding(bottom = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(amount, style = TextStyle(color = ColorProvider(color), fontSize = amountSize.sp,
                    fontWeight = FontWeight.Medium), maxLines = 1)
                if (size.height >= 78.dp) {
                    allowance?.let {
                        val spent = if (private) placeholder else Money.display(it.everydayDebitsToday)
                        Text("$spent spent today",
                            style = TextStyle(color = ColorProvider(Muted), fontSize = 10.sp), maxLines = 1)
                    }
                }
            }
        }
        if (compact) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (size.width >= 154.dp) {
                    Image(
                        provider = ImageProvider(dailyAllowanceScale(104, 54, indicator)),
                        contentDescription = null,
                        modifier = GlanceModifier.width(52.dp).height(27.dp),
                        contentScale = ContentScale.FillBounds
                    )
                }
                Box(GlanceModifier.defaultWeight()) { readout() }
            }
        } else {
            val naturalHeight = (size.width - 20.dp) * .43f + 5.dp
            val availableHeight = size.height - if (warning == null) 48.dp else 66.dp
            val chartHeight = minOf(naturalHeight, availableHeight, 120.dp).coerceAtLeast(28.dp)
            Box(GlanceModifier.fillMaxWidth().height(chartHeight), contentAlignment = Alignment.BottomCenter) {
                Image(
                    provider = ImageProvider(dailyAllowanceScale(
                        ((size.width.value - 20f) * 2).toInt().coerceAtLeast(1),
                        (chartHeight.value * 2).toInt(),
                        indicator
                    )),
                    contentDescription = null,
                    modifier = GlanceModifier.fillMaxSize(),
                    contentScale = ContentScale.FillBounds
                )
                readout()
            }
        }
        if (warning != null && size.height >= 87.dp) {
            Text(warning.label, modifier = GlanceModifier.padding(top = 3.dp),
                style = TextStyle(color = ColorProvider(Signal), fontSize = 11.sp), maxLines = 1)
        }
    }

    @Composable
    private fun BudgetHealthContent(health: BudgetHealth?) {
        if (health == null) {
            Text("Set a monthly budget", style = TextStyle(color = ColorProvider(Muted), fontSize = 14.sp), maxLines = 2)
            return
        }
        val (label, color) = when (health.pace) {
            BudgetPace.ON_TRACK -> "On track" to Color(0xFFA8D7B4)
            BudgetPace.CAUTION -> "Above pace" to Color(0xFFDFC58D)
            BudgetPace.BILLS_UNFUNDED -> "Bills underfunded" to Color(0xFFFF9494)
            BudgetPace.EXHAUSTED -> "Budget exhausted" to Color(0xFFFF9494)
            BudgetPace.OVERSPENDING -> "Overspending" to Color(0xFFFF9494)
        }
        val size = LocalSize.current
        Column(GlanceModifier.fillMaxWidth()) {
            Text(label, style = TextStyle(color = ColorProvider(color),
                fontSize = if (size.width < 160.dp) 16.sp else 19.sp, fontWeight = FontWeight.Medium), maxLines = 2)
            if (size.height >= 110.dp) {
                Image(
                    provider = ImageProvider(budgetPaceScale(health.marker)),
                    contentDescription = "$label on the budget pace scale",
                    modifier = GlanceModifier.fillMaxWidth().height(19.dp).padding(top = 3.dp),
                    contentScale = ContentScale.FillBounds
                )
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Caption("Healthy")
                    Spacer(GlanceModifier.defaultWeight())
                    Caption("Caution")
                    Spacer(GlanceModifier.defaultWeight())
                    Caption(if (size.width < 146.dp) "Over" else "Overspending")
                }
            }
            if (size.height >= 134.dp) {
                Row(GlanceModifier.fillMaxWidth().padding(top = 6.dp)) {
                    Box(GlanceModifier.defaultWeight()) { HealthMetric("Month elapsed", "${health.elapsedPercent}%") }
                    Box(GlanceModifier.defaultWeight()) {
                        HealthMetric(if (health.usesPlannedBills) "Everyday used" else "Consumed",
                            health.consumedPercent?.let { "$it%" } ?: "—")
                    }
                }
            }
        }
    }

    @Composable
    private fun HealthMetric(label: String, value: String) {
        Column {
            Text(value, style = TextStyle(color = ColorProvider(WidgetForeground),
                fontSize = if (value.length > 8) 11.sp else 15.sp, fontWeight = FontWeight.Medium), maxLines = 1)
            Caption(label)
        }
    }

    @Composable
    private fun Caption(text: String) {
        Text(text, style = TextStyle(color = ColorProvider(Muted), fontSize = 9.sp), maxLines = 1)
    }
}

private fun dailyAllowanceScale(width: Int, height: Int, indicator: DailyAllowanceIndicator): Bitmap {
    val bitmap = createBitmap(width, height)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val active = if (indicator.warning == null) WidgetForeground else Signal
    val inactive = if (indicator.warning == null) Line else SignalTrack
    val baseline = height - 5f
    val radius = minOf(width * .43f, baseline - 5f)
    val dotRadius = minOf(3.5f, radius * .021f)
    val intervals = DailyAllowanceIndicator.DOT_COUNT - 1
    for (index in 0..intervals) {
        val angle = Math.PI + Math.PI * index / intervals
        paint.color = (if (index < indicator.filledDots) active else inactive).toArgb()
        canvas.drawCircle(width / 2f + radius * kotlin.math.cos(angle).toFloat(),
            baseline + radius * kotlin.math.sin(angle).toFloat(), dotRadius, paint)
    }
    return bitmap
}

private fun budgetPaceScale(position: Int): Bitmap {
    val width = 440
    val segments = 40
    val step = width.toFloat() / segments
    val selected = (position * segments / 100).coerceAtMost(segments - 1)
    val bitmap = createBitmap(width, 64)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    for (index in 0 until segments) {
        paint.color = when {
            index < 16 -> 0xFF577764.toInt()
            index < 28 -> 0xFF8E784D.toInt()
            else -> 0xFF87545A.toInt()
        }
        if (index == selected) paint.color = 0xFFF2F2F2.toInt()
        val start = index * step + 1f
        canvas.drawRoundRect(start, 1f, start + step - 5f, 40f, 4f, 4f, paint)
    }
    val x = (selected + .5f) * step
    paint.color = 0xFFF2F2F2.toInt()
    val pointer = Path().apply {
        moveTo(x, 46f)
        lineTo(x - 5f, 56f)
        lineTo(x + 5f, 56f)
        close()
    }
    canvas.drawPath(pointer, paint)
    return bitmap
}

class AdvanceWidget : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        updateAppWidgetState(context, glanceId) { it[healthPageKey] = parameters[showHealth] == true }
        FinanceWidget().update(context, glanceId)
    }
    companion object { val showHealth = ActionParameters.Key<Boolean>("showBudgetHealth") }
}

class ToggleWidgetPrivacy : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        updateAppWidgetState(context, glanceId) { it[privacyKey] = it[privacyKey] != true }
        FinanceWidget().update(context, glanceId)
    }
}

class FinanceWidgetReceiver : DateAwareWidgetReceiver() {
    override val glanceAppWidget = FinanceWidget()
}
