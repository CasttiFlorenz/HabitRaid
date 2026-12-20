package com.habitraid.app.data

import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class HabitReminderSchedulerTest {
    private fun clock(now: String) = Clock.fixed(Instant.parse(now), ZoneOffset.UTC)

    @Test fun beijingMidnightIsStillUpcomingBeforeSixteenUtc() {
        val justBefore = clock("2026-12-31T15:59:59.999Z")
        assertEquals(Instant.parse("2026-12-31T16:00:00Z"), nextHabitReminder("00:00", justBefore))
    }

    @Test fun atTheScheduledInstantDoNotRepeatTheSameAlarm() {
        val midnight = clock("2026-12-31T16:00:00Z")
        assertEquals(Instant.parse("2027-01-01T16:00:00Z"), nextHabitReminder("00:00", midnight))
    }

    @Test fun aPassedTimeAdvancesToTheNextBeijingDay() {
        val justAfter = clock("2026-12-20T00:30:00.001Z")
        assertEquals(Instant.parse("2026-12-21T00:30:00Z"), nextHabitReminder("08:30", justAfter))
    }

    @Test fun aDelayedNightAlarmDoesNotSkipTonightsReminder() {
        // The previous 23:59 alarm was delivered at 00:02 Beijing time.
        val afterMidnight = clock("2026-12-19T16:02:00Z")
        assertEquals(Instant.parse("2026-12-20T15:59:00Z"), nextHabitReminder("23:59", afterMidnight))
    }

    @Test fun deviceZoneChangesDoNotShiftTheAlarmEvenDuringDaylightSavingTransitions() {
        // During the Los Angeles spring transition, 02:30 does not exist locally.
        val now = clock("2026-03-08T09:59:59Z")
        for (zone in listOf("America/Los_Angeles", "Asia/Shanghai", "Pacific/Kiritimati", "UTC")) {
            assertEquals(zone, Instant.parse("2026-03-08T18:30:00Z"),
                nextHabitReminder("02:30", now.withZone(ZoneId.of(zone))))
        }
    }
}
