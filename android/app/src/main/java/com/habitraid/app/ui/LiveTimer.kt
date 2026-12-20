package com.habitraid.app.ui

import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.habitraid.app.data.CheckInTimer
import kotlinx.coroutines.delay

/** Display estimate only. Server snapshots and check-in validation remain authoritative. */
internal class TimerDisplayAnchor(private val timer: CheckInTimer?, private val startedAt: Long) {
    fun seconds(now: Long): Int {
        val base = timer?.elapsedSeconds?.coerceAtLeast(0)?.toLong() ?: 0L
        val extra = if (timer?.status == "Running") ((now - startedAt).coerceAtLeast(0L) / 1_000L) else 0L
        return (base + extra).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }
}

@Composable
fun rememberTimerSeconds(timer: CheckInTimer?): Int {
    // Monotonic time avoids jumps when the device's wall clock or timezone changes.
    // Keeping the anchor across lifecycle stops includes time spent in the background.
    val anchor = remember(timer) { TimerDisplayAnchor(timer, SystemClock.elapsedRealtime()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var value by remember(anchor) { mutableIntStateOf(anchor.seconds(SystemClock.elapsedRealtime())) }
    LaunchedEffect(anchor, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            do {
                value = anchor.seconds(SystemClock.elapsedRealtime())
                if (timer?.status != "Running") break
                delay(250L)
            } while (true)
        }
    }
    return if (timer?.status == "Running") value else timer?.elapsedSeconds?.coerceAtLeast(0) ?: 0
}

internal fun timerDelayMillis(plan: com.habitraid.app.data.CheckInPlan, timer: CheckInTimer?): Long? {
    val target = plan.targetDurationSeconds?.takeIf { it > 0 } ?: return null
    if (timer == null || plan.method != "timed" || plan.version != timer.planVersion ||
        plan.habitId != timer.habitId || timer.status !in setOf("Running", "Paused")) return null
    val remaining = (target - timer.elapsedSeconds.coerceAtLeast(0)).coerceAtLeast(0)
    return if (timer.status == "Paused" && remaining > 0) null else remaining * 1000L
}

internal fun timerRequestId(timer: CheckInTimer): java.util.UUID =
    java.util.UUID.nameUUIDFromBytes("timed-check-in:${timer.id}".toByteArray())
