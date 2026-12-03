package com.example.aftermath.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.glance.*
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.*
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.layout.*
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.example.aftermath.AftermathApp
import com.example.aftermath.domain.Insights
import com.example.aftermath.domain.Money
import kotlinx.coroutines.flow.first
import java.math.BigInteger

private val pageKey = intPreferencesKey("page")
private val privacyKey = booleanPreferencesKey("private")
class FinanceWidget : GlanceAppWidget() {
    override val stateDefinition = PreferencesGlanceStateDefinition
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as AftermathApp
        val dashboard = app.ledger.dashboard()
        val allowance = dashboard.allowance
        val hideByDefault = app.preferences.values.first()[booleanPreferencesKey("widget.private")] != false
        val latest = dashboard.recent.firstOrNull()
        val progress = listOf(
            allowance?.let { percentUsed(it.todayDebits, it.allocatedToday) },
            allowance?.let { percentUsed(it.debits - it.credits, requireNotNull(dashboard.period).amount.toBigInteger()) }
        )
        val forecast = if (hideByDefault) null else dashboard.config.accountId?.let { account ->
            Insights.summarize(app.ledger.observeAnalytics(account).first(), dashboard.day, allowance).forecast
        }
        val data = listOf(
            "Daily allowance" to allowance?.availableToday?.let(Money::display),
            "Monthly budget left" to allowance?.remaining?.let(Money::display),
            "Latest ${latest?.direction?.name?.lowercase() ?: "transaction"}" to latest?.amount?.let(Money::display),
            "Forecast · month-end" to forecast?.remaining?.let(Money::display),
            "Spent today" to allowance?.todayDebits?.let(Money::display)
        )
        provideContent {
            val prefs = currentState<Preferences>()
            val page = (prefs[pageKey] ?: 0).mod(data.size)
            val private = hideByDefault || prefs[privacyKey] == true
            val (label, amount) = data[page]
            Column(GlanceModifier.fillMaxSize().background(Color(0xFF191919)).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label(label, 12)
                    Spacer(GlanceModifier.defaultWeight())
                    if (!hideByDefault) {
                        Text(if (private) "Show" else "Hide", GlanceModifier.clickable(actionRunCallback<ToggleWidgetPrivacy>())
                            .padding(horizontal = 8.dp), style = TextStyle(color = ColorProvider(Color.White), fontSize = 12.sp))
                    }
                    Text("›", GlanceModifier.clickable(actionRunCallback<AdvanceWidget>(
                        actionParametersOf(AdvanceWidget.page to ((page + 1) % data.size)))).padding(horizontal = 10.dp),
                        style = TextStyle(color = ColorProvider(Color.White), fontSize = 20.sp))
                }
                Label(if (private) "••••" else amount ?: "—", 24)
                if (!private && LocalSize.current.height >= 100.dp) {
                    progress.getOrNull(page)?.let {
                        LinearProgressIndicator(
                            progress = it / 100f,
                            modifier = GlanceModifier.fillMaxWidth().padding(top = 5.dp),
                            color = ColorProvider(Color(0xFFF2F2F2)),
                            backgroundColor = ColorProvider(Color(0xFF4A4A4A))
                        )
                        Label("$it% used", 11)
                    }
                    if (page == 3 && forecast != null) {
                        Label(if (forecast.remaining.signum() < 0) "Projected deficit" else "Within projected budget", 11)
                    }
                }
                if (page == 4 && !private && LocalSize.current.height >= 116.dp) {
                    Label("Available ${allowance?.availableToday?.let(Money::display) ?: "—"}", 12)
                    Label("Remaining ${allowance?.remaining?.let(Money::display) ?: "—"}", 12)
                }
            }
        }
    }

    private fun percentUsed(used: BigInteger, limit: BigInteger): Int? =
        if (limit.signum() <= 0) null else
            ((used * 100.toBigInteger()) / limit).max(BigInteger.ZERO).min(100.toBigInteger()).toInt()

    @Composable private fun Label(text: String, size: Int) {
        Text(text, style = TextStyle(color = ColorProvider(Color.White), fontSize = size.sp), maxLines = 1)
    }
}

class AdvanceWidget : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        updateAppWidgetState(context, glanceId) { it[pageKey] = parameters[page] ?: 0 }
        FinanceWidget().update(context, glanceId)
    }
    companion object { val page = ActionParameters.Key<Int>("page") }
}

class ToggleWidgetPrivacy : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        updateAppWidgetState(context, glanceId) { it[privacyKey] = it[privacyKey] != true }
        FinanceWidget().update(context, glanceId)
    }
}

class FinanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = FinanceWidget()
}
