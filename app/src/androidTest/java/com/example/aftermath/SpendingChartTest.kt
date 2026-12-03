package com.example.aftermath

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.aftermath.domain.Money
import com.example.aftermath.domain.MonthRecord
import com.example.aftermath.ui.SpendingChart
import com.example.aftermath.ui.theme.AftermathTheme
import java.time.YearMonth
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpendingChartTest {
    @get:Rule val rule = createComposeRule()

    @Test fun chartSwitchesSeriesAndKeepsEmptyMonthsVisible() {
        val current = YearMonth.of(2026, 12)
        val october = MonthRecord(current.minusMonths(2), 12_300.toBigInteger(), 4_500.toBigInteger(), 6)
        val december = MonthRecord(current, 2_900.toBigInteger(), 2_000.toBigInteger(), 4)
        rule.setContent { AftermathTheme { SpendingChart(listOf(december, october), current) } }

        rule.onNodeWithText("December 2026 so far").assertIsDisplayed()
        rule.onNodeWithContentDescription("October 2026, ${Money.display(october.debits)}").performClick()
        rule.onNodeWithText("October 2026").assertIsDisplayed()
        rule.onNode(hasText("Credits") and hasClickAction()).performClick()
        rule.onNodeWithContentDescription("October 2026, ${Money.display(october.credits)}").assertIsDisplayed()
        rule.onNodeWithContentDescription("November 2026, No recorded transactions").performClick()
        rule.onNodeWithText("No recorded transactions for this month").assertIsDisplayed()
    }
}
