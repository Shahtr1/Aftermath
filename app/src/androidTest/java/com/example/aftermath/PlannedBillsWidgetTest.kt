package com.example.aftermath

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
import com.example.aftermath.domain.BillBudget
import com.example.aftermath.domain.BudgetEngine
import com.example.aftermath.domain.DailyTotals
import com.example.aftermath.domain.Money
import com.example.aftermath.widget.FinanceWidget
import java.math.BigInteger
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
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

    private suspend fun render(debits: BigInteger, showHealth: Boolean, hideAmounts: Boolean): List<String> {
        val allowance = BudgetEngine.calculate(3_000_000, null, today,
            listOf(DailyTotals(today, debits, BigInteger.ZERO, 1)), plan)
        val health = BudgetEngine.health(3_000_000, allowance, today)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val renderer = FinanceWidget()
        val widget = object : GlanceAppWidget() {
            override suspend fun provideGlance(context: Context, id: GlanceId) {
                provideContent { renderer.FinanceContent(allowance, health, showHealth, false, hideAmounts) }
            }
        }
        val views = widget.compose(context, size = DpSize(166.dp, 164.dp))
        return withContext(Dispatchers.Main) { textViews(views.apply(context, null)).toList() }
    }

    private fun textViews(view: View): Sequence<String> = sequence {
        if (view is TextView) yield(view.text.toString())
        if (view is ViewGroup) repeat(view.childCount) { yieldAll(textViews(view.getChildAt(it))) }
    }
}
