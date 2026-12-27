package com.example.aftermath.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.createBitmap
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.example.aftermath.AftermathApp
import com.example.aftermath.R
import com.example.aftermath.data.EntryFilter
import com.example.aftermath.data.Ledger
import com.example.aftermath.data.dailyTotals
import com.example.aftermath.domain.Direction
import com.example.aftermath.domain.SpendingHeatMap
import com.example.aftermath.ui.theme.Muted
import com.example.aftermath.ui.theme.SpendingHeatColors
import com.example.aftermath.ui.theme.SpendingHeatLabels
import com.example.aftermath.ui.theme.spendingHeatContentColor
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle as DateTextStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

private val displayedMonthKey = stringPreferencesKey("displayedMonth")

class SpendingHeatWidget : GlanceAppWidget() {
    override val stateDefinition = PreferencesGlanceStateDefinition
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as AftermathApp
        val ledger = app.ledger
        val dates = app.observeWidgetDate()
        val initialDate = ledger.today()
        val initialPrefs = getAppWidgetState(context, PreferencesGlanceStateDefinition, id)
        val initialMonth = initialPrefs.displayedMonth(initialDate)
        val initialHeatMap = ledger.observeHeatMap(initialMonth, initialDate).first()
        provideContent {
            val today by dates.collectAsState(initialDate)
            val month = currentState<Preferences>().displayedMonth(today)
            key(month, today) {
                val heatMaps = remember { ledger.observeHeatMap(month, today) }
                val initial = remember {
                    if (month == initialMonth && today == initialDate) initialHeatMap
                    else SpendingHeatMap(month, emptyList())
                }
                val heatMap by heatMaps.collectAsState(initial)
                CalendarContent(heatMap, today)
            }
        }
    }
}

private fun Preferences.displayedMonth(today: LocalDate): YearMonth =
    this[displayedMonthKey]?.let(YearMonth::parse) ?: YearMonth.from(today)

private fun Ledger.observeHeatMap(month: YearMonth, today: LocalDate) =
    if (month > YearMonth.from(today)) {
        flowOf(SpendingHeatMap(month, emptyList()))
    } else {
        search(EntryFilter(from = month.atDay(1), until = minOf(month.atEndOfMonth(), today),
            direction = Direction.DEBIT, limit = -1))
            .map { SpendingHeatMap(month, dailyTotals(it)) }
            .flowOn(Dispatchers.Default)
    }

@Composable
private fun CalendarContent(heatMap: SpendingHeatMap, today: LocalDate) {
    val month = heatMap.month
    val size = LocalSize.current
    val locale = LocalContext.current.resources.configuration.locales[0]
    val monthName = month.month.getDisplayName(DateTextStyle.FULL, locale)
    val title = "$monthName ${month.year}"
    val currentMonth = YearMonth.from(today)
    val highlightedDay = today.dayOfMonth.takeIf { month == currentMonth }
    val lastActiveDay = when {
        month > currentMonth -> 0
        highlightedDay != null -> highlightedDay
        else -> month.lengthOfMonth()
    }
    val height = (size.height - 52.dp).coerceAtLeast(42.dp)
    val bitmap = remember(heatMap, highlightedDay, lastActiveDay, size.width, height) {
        val gridWidth = (size.width.value - 20f).coerceAtLeast(1f)
        val scale = minOf(2f, 700f / gridWidth, 500f / height.value)
        renderHeatMap(heatMap, highlightedDay, lastActiveDay,
            (gridWidth * scale).toInt().coerceAtLeast(1), (height.value * scale).toInt().coerceAtLeast(1))
    }
    val dayDescriptions = (1..month.lengthOfMonth()).mapNotNull { day ->
        heatMap.intensity(day).takeIf { it > 0 }?.let { "$day: ${SpendingHeatLabels[it]}" }
    }.joinToString()
    val description = buildString {
        append("$title calendar.")
        if (highlightedDay != null) append(" Today is $highlightedDay.")
        if (dayDescriptions.isNotEmpty()) append(" Spending intensity by date, relative to this month. $dayDescriptions")
        else if (month <= currentMonth) append(" No debits observed.")
    }
    val openCalendar = openWidgetPage(LocalContext.current, "calendar?month=$month")
    Column(GlanceModifier.fillMaxSize().background(WidgetBackground).clickable(openCalendar).padding(10.dp)) {
        Row(GlanceModifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
            MonthArrow(R.drawable.ic_widget_chevron_left, "Previous month", -1)
            Text(title, modifier = GlanceModifier.defaultWeight(),
                style = TextStyle(color = ColorProvider(Muted), fontSize = 12.sp, textAlign = TextAlign.Center), maxLines = 2)
            MonthArrow(R.drawable.ic_widget_chevron_right, "Next month", 1)
        }
        Image(ImageProvider(bitmap), contentDescription = description,
            modifier = GlanceModifier.fillMaxWidth().height(height), contentScale = ContentScale.FillBounds)
    }
}

@Composable
private fun MonthArrow(icon: Int, description: String, step: Int) {
    WidgetIconButton(icon, description, actionRunCallback<ChangeCalendarMonth>(
        actionParametersOf(ChangeCalendarMonth.stepKey to step)))
}

private fun renderHeatMap(heatMap: SpendingHeatMap, today: Int?, lastActiveDay: Int, width: Int, height: Int) =
    createBitmap(width, height).also { bitmap ->
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val columnWidth = width / 7f
        val headerHeight = 22f
        val rowHeight = (height - headerHeight) / heatMap.weeks
        val diameter = minOf(rowHeight, columnWidth) * .84f
        val radius = diameter / 2f
        paint.color = Muted.toArgb()
        paint.textSize = minOf(17f, columnWidth * .42f)
        listOf("Su", "Mo", "Tu", "We", "Th", "Fr", "Sa").forEachIndexed { column, label ->
            canvas.drawText(label, (column + .5f) * columnWidth, 16f, paint)
        }
        paint.textSize = minOf(23f, diameter * .56f)
        val baseline = (paint.ascent() + paint.descent()) * .5f
        repeat(heatMap.weeks) { week ->
            repeat(7) { column ->
                val day = heatMap.dayAt(week, column)
                if (day != null) {
                    val level = heatMap.intensity(day)
                    val x = (column + .5f) * columnWidth
                    val y = headerHeight + (week + .5f) * rowHeight
                    val isActiveDay = day <= lastActiveDay
                    if (isActiveDay) {
                        paint.color = SpendingHeatColors[level].toArgb()
                        canvas.drawCircle(x, y, radius, paint)
                    }
                    paint.color = if (isActiveDay) {
                        spendingHeatContentColor(level, WidgetForeground).toArgb()
                    } else {
                        0xFF808087.toInt()
                    }
                    if (day == today) {
                        paint.style = Paint.Style.STROKE
                        paint.strokeWidth = minOf(2.8f, radius * .2f)
                        canvas.drawCircle(x, y, radius - paint.strokeWidth, paint)
                        paint.style = Paint.Style.FILL
                    }
                    paint.isFakeBoldText = level == SpendingHeatMap.MAX_INTENSITY
                    canvas.drawText(day.toString(), x, y - baseline, paint)
                }
            }
        }
    }

class ChangeCalendarMonth : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val step = parameters[stepKey] ?: return
        val today = (context.applicationContext as AftermathApp).ledger.today()
        updateAppWidgetState(context, glanceId) { prefs ->
            val month = prefs.displayedMonth(today).plusMonths(step.toLong())
            if (month == YearMonth.from(today)) prefs.remove(displayedMonthKey)
            else prefs[displayedMonthKey] = month.toString()
        }
        SpendingHeatWidget().update(context, glanceId)
    }

    companion object {
        val stepKey = ActionParameters.Key<Int>("calendarMonthStep")
    }
}

class SpendingHeatWidgetReceiver : DateAwareWidgetReceiver() {
    override val glanceAppWidget = SpendingHeatWidget()
}
