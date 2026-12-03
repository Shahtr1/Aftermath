package com.example.aftermath

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.provideContent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.aftermath.domain.BillBudget
import com.example.aftermath.domain.BudgetEngine
import com.example.aftermath.domain.DailyTotals
import com.example.aftermath.domain.Money
import com.example.aftermath.widget.FinanceWidget
import com.example.aftermath.widget.FinanceWidgetReceiver
import java.math.BigInteger
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlannedBillsWidgetTest {
    private val today = LocalDate.of(2026, 4, 1)
    private val rent = 1_200_000.toBigInteger()
    private val plan = BillBudget(1_500_000.toBigInteger(), mapOf(today to rent))

    @Test fun paidRentShowsEverydayAllowanceAndKeepsWidgetPrivacy() = runBlocking {
        val visible = render(debits = rent, showHealth = false, hideAmounts = false)
        assertTrue(Money.display(50_000L) in visible)
        assertTrue("${Money.display(0L)} spent today" in visible)
        assertFalse(visible.any { Money.display(rent) in it })
        val hidden = render(debits = rent, showHealth = false, hideAmounts = true)
        assertTrue("••••" in hidden)
        assertFalse(hidden.any { '₹' in it })
    }

    @Test fun budgetHealthShowsEverydayPaceAndActualOverspending() = runBlocking {
        val onTrack = render(debits = rent, showHealth = true, hideAmounts = false)
        assertTrue("Everyday used" in onTrack)
        assertTrue("On track" in onTrack)
        assertTrue("0%" in onTrack)
        assertTrue("Bills underfunded" in render(debits = 2_900_000.toBigInteger(), showHealth = true, hideAmounts = false))
        assertTrue("Overspending" in render(debits = 3_000_001.toBigInteger(), showHealth = true, hideAmounts = false))
    }

    @Test fun dailyAllowanceClearsYesterdaysWarningAtRollover() = runBlocking {
        val debits = 1_400_000.toBigInteger()
        assertTrue("No daily allowance left" in render(debits, showHealth = false, hideAmounts = false))
        val nextDay = render(debits, showHealth = false, hideAmounts = false, day = today.plusDays(1))
        assertFalse("No daily allowance left" in nextDay)
        assertTrue("${Money.display(0L)} spent today" in nextDay)
    }

    @Test fun arrowSwitchesTheHostedWidgetInBothDirections(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = AppWidgetManager.getInstance(context)
        val provider = ComponentName(context, FinanceWidgetReceiver::class.java)
        val host = AppWidgetHost(context, 24680)
        val id = host.allocateAppWidgetId()
        try {
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            automation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
            try {
                assertTrue(manager.bindAppWidgetIdIfAllowed(id, provider))
            } finally {
                automation.dropShellPermissionIdentity()
            }
            val widget = withContext(Dispatchers.Main) {
                host.createView(context, id, requireNotNull(manager.getAppWidgetInfo(id))).also {
                    host.startListening()
                }
            }

            tapArrow(widget, "Show budget health")
            tapArrow(widget, "Show daily allowance")
            awaitArrow(widget, "Show budget health")
        } finally {
            withContext(Dispatchers.Main) {
                host.stopListening()
                host.deleteAppWidgetId(id)
            }
        }
    }

    private suspend fun tapArrow(widget: View, description: String) {
        withContext(Dispatchers.Main) {
            val arrow = awaitArrow(widget, description)
            val button = generateSequence(arrow) { it.parent as? View }.first { it.isClickable }
            assertTrue(button.performClick())
        }
    }

    private suspend fun awaitArrow(widget: View, description: String): View =
        withTimeout(15_000) {
            var arrow = withContext(Dispatchers.Main) {
                descendants(widget).firstOrNull { it.contentDescription == description }
            }
            while (arrow == null) {
                delay(50)
                arrow = withContext(Dispatchers.Main) {
                    descendants(widget).firstOrNull { it.contentDescription == description }
                }
            }
            arrow
        }

    private suspend fun render(
        debits: BigInteger, showHealth: Boolean, hideAmounts: Boolean, day: LocalDate = today
    ): List<String> {
        val allowance = BudgetEngine.calculate(3_000_000, null, day,
            listOf(DailyTotals(today, debits, BigInteger.ZERO, 1)), plan)
        val health = BudgetEngine.health(3_000_000, allowance, day)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val renderer = FinanceWidget()
        val widget = object : GlanceAppWidget() {
            override suspend fun provideGlance(context: Context, id: GlanceId) {
                provideContent { renderer.FinanceContent(allowance, health, showHealth, false, hideAmounts) }
            }
        }
        val views = widget.compose(context, size = DpSize(166.dp, 164.dp))
        return withContext(Dispatchers.Main) {
            descendants(views.apply(context, null)).filterIsInstance<TextView>().map { it.text.toString() }.toList()
        }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) repeat(view.childCount) { yieldAll(descendants(view.getChildAt(it))) }
    }
}
