package com.habitraid.app.ui

import com.habitraid.app.data.CheckInTimer
import org.junit.Assert.*
import org.junit.Test

class LiveTimerTest {
    private val running = CheckInTimer("t1", "h1", 1, "Running", 1, 30, null)
    @Test fun runningAdvancesWithoutNetworkAndIncludesBackgroundTime() {
        val anchor = TimerDisplayAnchor(running, 1_000L)
        assertEquals(30, anchor.seconds(1_999L))
        assertEquals(31, anchor.seconds(2_000L))
        assertEquals(150, anchor.seconds(121_000L))
        assertEquals(30, running.elapsedSeconds) // The business receipt must never be mutated.
    }
    @Test fun pausedAndTerminalTimersDoNotAdvance() {
        for (status in listOf("Paused", "Completed", "Cancelled"))
            assertEquals(30, TimerDisplayAnchor(running.copy(status = status), 0).seconds(90_000))
    }
    @Test fun freshServerReceiptReanchorsAfterPauseAndResume() {
        assertEquals(90, TimerDisplayAnchor(running, 0).seconds(60_000))
        val paused = running.copy(status = "Paused", stateVersion = 2, elapsedSeconds = 87)
        assertEquals(87, TimerDisplayAnchor(paused, 60_000).seconds(90_000))
        val resumed = paused.copy(status = "Running", stateVersion = 3)
        assertEquals(89, TimerDisplayAnchor(resumed, 90_000).seconds(92_000))
    }
    @Test fun differentHabitAndAbsentTimerCannotReusePreviousSeconds() {
        assertEquals(0, TimerDisplayAnchor(null, 0).seconds(90_000))
        assertEquals(2, TimerDisplayAnchor(running.copy(id = "t2", habitId = "h2", elapsedSeconds = 0), 90_000).seconds(92_000))
    }
    @Test fun invalidInputAndLargeDurationsStayInDisplayRange() {
        assertEquals(0, TimerDisplayAnchor(running.copy(elapsedSeconds = -1), 1_000).seconds(0))
        assertEquals(Int.MAX_VALUE, TimerDisplayAnchor(running.copy(elapsedSeconds = Int.MAX_VALUE), 0).seconds(10_000))
    }
}
