package com.example.aftermath

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.aftermath.core.database.Entry
import com.example.aftermath.core.database.PlannedBill
import com.example.aftermath.data.PlannedBillStatus
import com.example.aftermath.domain.Direction
import com.example.aftermath.ui.AddBillOptions
import com.example.aftermath.ui.BillDetails
import com.example.aftermath.ui.MonthPaymentsDialog
import com.example.aftermath.ui.MonthlyBillsOverview
import com.example.aftermath.ui.PlannedBillEditor
import com.example.aftermath.ui.theme.AftermathTheme
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlannedBillEditorTest {
    @get:Rule val rule = createComposeRule()

    @Test fun newBillRequiresValidPaiseAndAnOptionalExactDescription() {
        var saved: Triple<String, Long, String?>? = null
        rule.setContent {
            AftermathTheme {
                PlannedBillEditor(PlannedBill(accountId = 1, name = "", amount = 0), false, {}) { name, amount, match ->
                    saved = Triple(name, amount, match)
                }
            }
        }
        val save = rule.onNodeWithText("Save bill")
        save.assertIsNotEnabled()
        rule.onNodeWithText("Bill name").performTextInput("Rent")
        rule.onNodeWithText("Monthly amount (₹)").performTextInput("0")
        save.assertIsNotEnabled()
        rule.onNodeWithText("Monthly amount (₹)").performTextReplacement("12000.50")
        rule.onNodeWithText("Transaction description").assertDoesNotExist()
        rule.onNodeWithText("Find payments automatically").performClick()
        rule.onNodeWithText("Transaction description").performTextInput("ab")
        save.assertIsNotEnabled()
        rule.onNodeWithText("Transaction description").performTextReplacement("Example Rent")
        save.assertIsEnabled().performClick()
        rule.runOnIdle { assertEquals(Triple("Rent", 1_200_050L, "Example Rent"), saved) }
    }

    @Test fun suggestedBillRequiresConfirmationAndCanBeSavedWithoutAutomaticMatching() {
        var saved: Triple<String, Long, String?>? = null
        rule.setContent {
            AftermathTheme {
                PlannedBillEditor(PlannedBill(accountId = 1, name = "Broadband", amount = 50_000,
                    matchDescription = "Example Internet"), false, {}) { name, amount, match ->
                    saved = Triple(name, amount, match)
                }
            }
        }
        rule.runOnIdle { assertEquals(null, saved) }
        rule.onNodeWithText("Find payments automatically").performClick()
        rule.onNodeWithText("Transaction description").assertDoesNotExist()
        rule.onNodeWithText("Save bill").performClick()
        rule.runOnIdle { assertEquals(Triple("Broadband", 50_000L, null), saved) }
    }

    @Test fun selectingACurrentDebitPrefillsTheEditorAndLinksOnlyOnSave() {
        val available = debit(1, "Water utility", 15_650)
        val linked = debit(2, "Broadband service", 50_000)
        var saved: Pair<Triple<String, Long, String?>, Long?>? = null
        rule.setContent {
            AftermathTheme {
                var choosing by remember { mutableStateOf(false) }
                var payment by remember { mutableStateOf<Entry?>(null) }
                val selected = payment
                when {
                    selected != null -> PlannedBillEditor(PlannedBill(accountId = 1, name = selected.description,
                        amount = selected.amount, matchDescription = selected.description), false, {}, selected) { name, amount, match ->
                        saved = Triple(name, amount, match) to selected.id
                    }
                    choosing -> MonthPaymentsDialog(YearMonth.of(2026, 4), listOf(available, linked), mapOf(2L to "Internet"),
                        choosing = true, close = { choosing = false }) { payment = it }
                    else -> AddBillOptions(close = {}, fromPayment = { choosing = true }, manually = {})
                }
            }
        }
        rule.onNodeWithText("Use a payment").performClick()
        rule.onNodeWithText("Broadband service").assertDoesNotExist()
        rule.onNodeWithText("Search payments").performTextInput("156.50")
        rule.onNodeWithText("Water utility").assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(null, saved) }
        rule.onNodeWithText("156.50").assertIsDisplayed()
        rule.onNodeWithText("Payment to apply this month").assertIsDisplayed()
        rule.onNodeWithText("Save bill").performClick()
        rule.runOnIdle { assertEquals(Triple("Water utility", 15_650L, "Water utility") to 1L, saved) }
    }

    @Test fun monthlyReviewCanShowJustLinkedBillsAndOpenThePayment() {
        val linked = debit(2, "Broadband service", 50_000)
        var opened: Long? = null
        rule.setContent {
            AftermathTheme {
                MonthPaymentsDialog(YearMonth.of(2026, 4), listOf(debit(1, "Water utility", 15_650), linked),
                    mapOf(2L to "Internet"), choosing = false, close = {}) { opened = it.id }
            }
        }
        rule.onNodeWithText("Water utility").assertIsDisplayed()
        rule.onNodeWithText("Bill payments only").performClick()
        rule.onNodeWithText("Water utility").assertDoesNotExist()
        rule.onNodeWithText("Search payments").performTextInput("Internet")
        rule.onNodeWithText("Broadband service").assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(2L, opened) }
    }

    @Test fun overviewShowsPaidAndPendingBillsAndOffersPaymentActionsFromDetails() {
        val rent = PlannedBillStatus(PlannedBill(1, 1, "Rent", 1_200_000), 1_200_000.toBigInteger(), setOf(1L), null)
        val power = PlannedBillStatus(PlannedBill(2, 1, "Power", 20_000), 0.toBigInteger(), emptySet(), null)
        val water = PlannedBillStatus(PlannedBill(3, 1, "Water", 10_000), 5_000.toBigInteger(), setOf(2L), null)
        var action: String? = null
        rule.setContent {
            AftermathTheme {
                val statuses = listOf(rent, power, water)
                var selected by remember { mutableStateOf<Long?>(null) }
                MonthlyBillsOverview(YearMonth.of(2026, 4), statuses, null, add = {}, payments = {}, open = { selected = it })
                statuses.firstOrNull { it.bill.id == selected }?.let {
                    BillDetails(it, false, { selected = null }, { action = "find" }, { action = "see" }, {}, {})
                }
            }
        }
        rule.onNodeWithText("Paid this month").assertIsDisplayed()
        rule.onNodeWithText("Still to pay").assertIsDisplayed()
        rule.onNodeWithText("To pay").assertIsDisplayed()
        rule.onNodeWithText("Partly paid", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Power").performClick()
        rule.onNodeWithText("Find a payment for this bill").performClick()
        rule.runOnIdle { assertEquals("find", action) }
        rule.onNodeWithText("Close").performClick()
        rule.onNodeWithText("Rent").performClick()
        rule.onNodeWithText("Find a payment for this bill").assertDoesNotExist()
        rule.onNodeWithText("See payments for this bill").performClick()
        rule.runOnIdle { assertEquals("see", action) }
    }

    private fun debit(id: Long, description: String, amount: Long) = Entry(
        id = id, accountId = 1, smsId = null, amount = amount, direction = Direction.DEBIT,
        day = LocalDate.of(2026, 4, 10).toEpochDay(), occurredAt = null, receivedAt = null, description = description,
        method = null, reference = null, balance = null, category = null, createdAt = 1, modifiedAt = 1
    )
}
