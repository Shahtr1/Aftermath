package com.example.aftermath

import com.example.aftermath.widget.nextWidgetMidnight
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetRefreshTest {
    @Test fun alarmTargetsTheNextFinancialMidnightAcrossMonthAndYear() {
        val beforeMidnight = Instant.parse("2026-12-31T18:29:59Z")
        assertEquals(Instant.parse("2026-12-31T18:30:00Z"), nextWidgetMidnight(beforeMidnight))
    }

    @Test fun alarmRearmsForTomorrowAfterRolloverEvenIfDeliveryWasDelayed() {
        val midnight = Instant.parse("2026-12-31T18:30:00Z")
        val followingMidnight = Instant.parse("2027-01-01T18:30:00Z")
        assertEquals(followingMidnight, nextWidgetMidnight(midnight))
        assertEquals(followingMidnight, nextWidgetMidnight(midnight.plusSeconds(59 * 60)))
    }
}
