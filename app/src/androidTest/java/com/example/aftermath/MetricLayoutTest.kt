package com.example.aftermath

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.aftermath.ui.Metric
import com.example.aftermath.ui.theme.AftermathTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MetricLayoutTest {
    @get:Rule val rule = createComposeRule()

    @Test fun helpIconSitsImmediatelyBeforeTheRightAlignedValue() {
        val help = "Configured monthly budget plus included credits, less included debits."
        rule.setContent {
            AftermathTheme {
                Column(Modifier.width(300.dp)) {
                    Metric("Remaining", "₹28,213.82", help)
                    Metric("Debits", "₹31,096.18")
                }
            }
        }

        val button = rule.onNodeWithContentDescription("About Remaining").assertIsDisplayed()
        val buttonBounds = button.getUnclippedBoundsInRoot()
        val remaining = rule.onNodeWithText("₹28,213.82").assertIsDisplayed().getUnclippedBoundsInRoot()
        val debits = rule.onNodeWithText("₹31,096.18").assertIsDisplayed().getUnclippedBoundsInRoot()

        assertTrue(buttonBounds.right <= remaining.left)
        assertTrue(remaining.left - buttonBounds.right <= 4.dp)
        assertTrue(remaining.right == debits.right)
        button.performClick()
        rule.onNodeWithText(help).assertIsDisplayed()
    }
}
