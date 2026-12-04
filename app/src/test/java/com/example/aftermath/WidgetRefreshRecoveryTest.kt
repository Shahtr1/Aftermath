package com.example.aftermath

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.aftermath.widget.WidgetRefresh
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class WidgetRefreshRecoveryTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test fun failedRefreshRemainsPendingUntilSuccessfullyRetried() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            temporaryFolder.root.resolve("widget.preferences_pb")
        }
        val failures = mutableListOf<String?>()
        var scheduled = 0
        var dispatches = 0
        val request = WidgetRefresh(
            store,
            scheduleRecovery = { scheduled++ },
            dispatch = { throw IllegalStateException("Launcher unavailable") },
            reportError = { _, error -> failures += error.message }
        )

        request.request()
        assertEquals(1, scheduled)
        assertFalse(request.recover())
        assertNull(request.observeRequestedAt().first())
        assertEquals(listOf("Launcher unavailable", "Launcher unavailable"), failures)

        val restarted = WidgetRefresh(
            store,
            scheduleRecovery = { error("Recovery must not enqueue another request") },
            dispatch = {
                dispatches++
                true
            },
            reportError = { _, error -> throw error }
        )
        assertTrue(restarted.recover())
        assertNotNull(restarted.observeRequestedAt().first())
        assertTrue(restarted.recover())
        assertEquals(1, dispatches)
    }

    @Test fun fastAttemptTimeoutLeavesRefreshForRecovery() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            temporaryFolder.root.resolve("widget.preferences_pb")
        }
        var attempts = 0
        val refresh = WidgetRefresh(
            store,
            scheduleRecovery = {},
            dispatch = {
                attempts++
                if (attempts == 1) awaitCancellation()
                true
            },
            reportError = { _, error -> throw error }
        )

        refresh.request()
        assertNull(refresh.observeRequestedAt().first())
        assertTrue(refresh.recover())
        assertNotNull(refresh.observeRequestedAt().first())
        assertEquals(2, attempts)
    }

    @Test fun smsReplayUsesAlreadyScheduledRecoveryAndRegularRefreshKeepsTheToken() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            temporaryFolder.root.resolve("widget.preferences_pb")
        }
        var scheduled = 0
        var dispatches = 0
        val refresh = WidgetRefresh(
            store,
            scheduleRecovery = { scheduled++ },
            dispatch = {
                dispatches++
                if (dispatches == 1) throw IllegalStateException("Launcher unavailable")
                true
            },
            reportError = { _, _ -> }
        )

        refresh.request("alert-1")
        refresh.request("alert-1")
        assertEquals(1, scheduled)
        assertEquals(1, dispatches)
        assertTrue(refresh.recover())
        refresh.request()
        refresh.request("alert-1")
        assertEquals(2, scheduled)
        assertEquals(3, dispatches)
    }

    @Test fun failedSchedulingAndDispatchLeaveTheCallerAbleToRetry() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            temporaryFolder.root.resolve("widget.preferences_pb")
        }
        var available = false
        val refresh = WidgetRefresh(
            store,
            scheduleRecovery = { if (!available) throw IOException("Scheduler unavailable") },
            dispatch = {
                if (!available) throw IOException("Launcher unavailable")
                true
            },
            reportError = { _, _ -> }
        )

        val failure = runCatching { refresh.request("alert-1") }.exceptionOrNull()
        assertTrue(failure is IOException)
        available = true
        refresh.request("alert-1")
        assertNotNull(refresh.observeRequestedAt().first())
    }
}
