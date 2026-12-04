package com.example.aftermath

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.aftermath.domain.BudgetEngine
import com.example.aftermath.domain.DailyTotals
import com.example.aftermath.ui.AllowancePanel
import com.example.aftermath.ui.theme.AftermathTheme
import java.math.BigInteger
import java.time.LocalDate
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AllowanceGaugeTest {
    @get:Rule val rule = createComposeRule()

    @Test fun homeCardChangesTintWithTheGaugeWarnings() {
        val date = LocalDate.parse("2026-04-01")
        val spent = mutableLongStateOf(8_999)
        rule.setContent {
            AftermathTheme {
                val total = DailyTotals(date, spent.longValue.toBigInteger(), BigInteger.ZERO, 1)
                Box(Modifier.testTag("allowance-card")) {
                    AllowancePanel(date, BudgetEngine.calculate(300_000, null, date, listOf(total)))
                }
            }
        }
        rule.onNodeWithText("Daily allowance is running low").assertDoesNotExist()
        assertTrue(cardTint() < 0)
        rule.runOnIdle { spent.longValue = 9_000 }
        rule.onNodeWithText("Daily allowance is running low").assertIsDisplayed()
        assertTrue(cardTint() > 0)
        rule.runOnIdle { spent.longValue = 10_000 }
        rule.onNodeWithText("No daily allowance left").assertIsDisplayed()
        assertTrue(cardTint() > 0)
        rule.runOnIdle { spent.longValue = 8_999 }
        rule.onNodeWithText("No daily allowance left").assertDoesNotExist()
        assertTrue(cardTint() < 0)
    }

    private fun cardTint(): Float {
        val image = rule.onNodeWithTag("allowance-card").captureToImage()
        val top = image.toPixelMap()[image.width / 2, image.height / 50]
        return top.red - top.green
    }
}
