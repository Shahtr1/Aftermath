package com.example.aftermath

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun homeShowsAllowanceAndTheTwoSectionsBeginCollapsed() {
        val preferences = ApplicationProvider.getApplicationContext<AftermathApp>().preferences
        val section = "section.search.filters"
        val syncSection = "section.settings.sync"
        val key = booleanPreferencesKey(section)
        val previous = runBlocking {
            val saved = preferences.values.first()
            preferences.set(section, null)
            preferences.set(syncSection, null)
            saved
        }
        try {
            rule.onNodeWithText("Available to spend today").assertIsDisplayed()
            rule.onNodeWithText("Transactions").performClick()
            rule.onNodeWithText("Search transactions").assertIsDisplayed()
            rule.onNodeWithText("Search filters").assertIsDisplayed()
            rule.onNodeWithText("Clear filters").assertDoesNotExist()
            rule.onNodeWithText("Search filters").performClick()
            rule.onNodeWithText("Clear filters").assertExists()
            runBlocking { withTimeout(5_000) { preferences.values.first { it[key] == true } } }
            rule.onNodeWithContentDescription("Settings").performClick()
            rule.onNodeWithText("Synchronization details").assertIsDisplayed()
            rule.onNodeWithText("Messages scanned").assertDoesNotExist()
            rule.onNodeWithText("Synchronization details").performClick()
            rule.onNodeWithText("Already handled").assertExists()
            runBlocking { withTimeout(5_000) { preferences.values.first { it[booleanPreferencesKey(syncSection)] == true } } }
        } finally {
            runBlocking {
                preferences.set(section, previous[key])
                preferences.set(syncSection, previous[booleanPreferencesKey(syncSection)])
            }
        }
    }

    @Test fun tabsCalendarAndTransactionFormStayReachable() {
        rule.onNodeWithText("Budget").performClick()
        rule.onNodeWithText("Current monthly budget").assertIsDisplayed()
        rule.onNodeWithText("Insights").performClick()
        rule.onNodeWithText("Financial insights").assertExists()
        rule.onNodeWithText("Transactions").performClick()
        rule.onNodeWithContentDescription("Financial calendar").performClick()
        rule.onNodeWithText("Total spending").assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Add transaction").performClick()
        rule.onNodeWithText("Amount in rupees").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("Search transactions").assertIsDisplayed()
    }
}
