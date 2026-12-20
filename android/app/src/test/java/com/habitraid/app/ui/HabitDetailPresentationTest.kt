package com.habitraid.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class HabitDetailPresentationTest {
    @Test fun targetsUseReadableMinutesWithoutRoundingAwaySeconds() {
        assertEquals("20 分钟", durationLabel(1200))
        assertEquals("20 分 5 秒", durationLabel(1205))
        assertEquals("59 秒", durationLabel(59))
    }

    @Test fun missingTargetIsDifferentFromZeroSecondsRecorded() {
        assertEquals("未设置", durationLabel(null))
        assertEquals("0 秒", durationLabel(0))
    }

    @Test fun timedPlanRetainsSecondsAndRejectsOverflow() {
        val clock = PlanFields(method = "timed", minutes = "1", seconds = "30")
        assertEquals(90, clock.duration)
        assertEquals(86400, clock.copy(hours = "24", minutes = "0", seconds = "0").duration)
        assertEquals(null, clock.copy(hours = "24", minutes = "0", seconds = "1").duration)
        assertEquals(null, clock.copy(minutes = "2147483647").duration)
        assertEquals(null, clock.copy(seconds = "60").duration)
        assertEquals(null, clock.copy(minutes = "", seconds = "0").duration)
    }
}
