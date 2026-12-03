package com.example.aftermath

import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.aftermath.domain.BudgetEngine
import com.example.aftermath.domain.DailyTotals
import com.example.aftermath.ui.AllowanceGauge
import com.example.aftermath.ui.theme.AftermathTheme
import java.math.BigInteger
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AllowanceGaugeTest {
    @get:Rule val rule = createComposeRule()

    @Test fun homeGaugeShowsLowAndExhaustedWarnings() {
        val date = LocalDate.parse("2026-04-01")
        val spent = mutableLongStateOf(8_999)
        rule.setContent {
            AftermathTheme {
                val total = DailyTotals(date, spent.longValue.toBigInteger(), BigInteger.ZERO, 1)
                AllowanceGauge(BudgetEngine.calculate(300_000, null, date, listOf(total)))
            }
        }
        rule.onNodeWithText("Daily allowance is running low").assertDoesNotExist()
        rule.runOnIdle { spent.longValue = 9_000 }
        rule.onNodeWithText("Daily allowance is running low").assertIsDisplayed()
        rule.runOnIdle { spent.longValue = 10_000 }
        rule.onNodeWithText("No daily allowance left").assertIsDisplayed()
    }
}
