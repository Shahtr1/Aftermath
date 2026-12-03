package com.example.aftermath

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.aftermath.ui.BackupPasswordContent
import com.example.aftermath.ui.theme.AftermathTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupPasswordLayoutTest {
    @get:Rule val rule = createComposeRule()

    @Test fun instructionsSitAboveThePasswordField() {
        val instructions = "Choose a password of at least 12 characters. Keep it to restore your backups. Android may run backups after the due date."
        rule.setContent {
            AftermathTheme {
                AlertDialog(
                    onDismissRequest = {},
                    title = { Text("Enable monthly backups") },
                    text = { BackupPasswordContent(instructions, "", {}) },
                    confirmButton = { TextButton(onClick = {}) { Text("Enable backups") } }
                )
            }
        }

        val message = rule.onNodeWithText(instructions).assertIsDisplayed().getUnclippedBoundsInRoot()
        val field = rule.onNode(hasSetTextAction()).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("Instructions should end before the password field starts", message.bottom < field.top)
    }
}
