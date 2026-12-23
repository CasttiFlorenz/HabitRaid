package com.habitraid.app.ui

import com.habitraid.app.data.*
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.util.UUID

class Issue353PlanFieldsTest {
    @Test fun homeLoadsWeeklyCountsWhenNoDailyTargetExists() {
        val plan = CheckInPlan("h", 2, "review", null, null, null, "次", 10)
        val auth = object : AuthRepository {
            override suspend fun sendRegistrationCode(email: String) = Unit
            override suspend fun register(email: String, password: String, code: String) = Unit
            override suspend fun login(email: String, password: String) = AuthSession(email, "token")
            override suspend fun currentAccount(accessToken: String) = "test@example.test"
            override suspend fun logout(accessToken: String) = Unit
        }
        val habits = object : HabitRepository {
            override suspend fun createHabit(accessToken: String, name: String, requestId: UUID) = Unit
            override suspend fun listHabits(accessToken: String) = listOf(HabitSummary("h", "阅读"))
        }
        val plans = object : HabitPlanRepository {
            override suspend fun getPlan(token: String, habitId: String) = plan
            override suspend fun savePlan(token: String, habitId: String, plan: CheckInPlan) = plan
            override suspend fun weeklyProgress(token: String, habitId: String) =
                WeeklyProgress(0, null, false, true, targetCount = 10, achievedCount = 2, unit = "次")
            override suspend fun submitCheckIn(token: String, habitId: String, plan: CheckInPlan, count: Int, requestId: UUID): CheckInRecord = error("not a count habit")
            override suspend fun startTimer(token: String, habitId: String, plan: CheckInPlan, requestId: UUID): CheckInTimer = error("not a timer")
            override suspend fun currentTimer(token: String, habitId: String): CheckInTimer = error("not a timer")
            override suspend fun changeTimer(token: String, habitId: String, timer: CheckInTimer, action: String): CheckInTimer = error("not a timer")
            override suspend fun submitTimedCheckIn(token: String, habitId: String, plan: CheckInPlan, timer: CheckInTimer, requestId: UUID): CheckInRecord = error("not a timer")
            override suspend fun listCheckIns(token: String, habitId: String, page: Int) = emptyList<CheckInRecord>()
        }
        val model = HomeViewModel(auth, CoroutineScope(Dispatchers.Unconfined), habits = habits, planRepository = plans)
        model.login("test@example.test", "password123")
        model.refreshHabits()
        val card = model.habitList.value.cards.getValue("h")
        assertEquals(10, card.progress!!.target)
        assertEquals(2, card.progress!!.achieved)
        assertEquals("次", card.progress!!.displayUnit)
        assertEquals(HabitHomeAction.Review, habitHomeAction(HabitSummary("h", "阅读"), card))
    }

    @Test fun reviewAcceptsTenAndRejectsInvalidTargets() {
        val fields = PlanFields(method = "review", weeklyCount = "10")
        assertTrue(fields.valid)
        assertEquals(10, fields.weeklyTargetCount)
        assertNull(fields.weeklyDays); assertNull(fields.quantity); assertNull(fields.duration)
        for (value in listOf("0", "-1", "", "1.5", "2147483648")) {
            assertFalse(value, fields.copy(weeklyCount = value).valid)
        }
        assertTrue(fields.copy(weeklyCount = "2147483647").valid)
    }

    @Test fun reopenAndSwitchNeverSubmitHiddenTargets() {
        val plan = CheckInPlan("h", 2, "review", null, null, null, "次", 10)
        val fields = PlanFields.from(plan)
        assertEquals("review", fields.method); assertEquals("10", fields.weeklyCount)
        val timer = fields.copy(method = "timed")
        assertTrue(timer.valid); assertNull(timer.weeklyTargetCount); assertNull(timer.quantity)
        assertEquals(1200, timer.duration)
        val count = fields.copy(method = "count")
        assertTrue(count.valid); assertNull(count.weeklyTargetCount); assertNull(count.duration)
    }

    @Test fun legacyPlansRetainTheirOriginalTargetsAndReviewIsConfigured() {
        assertEquals("count", PlanFields.from(CheckInPlan("new", 1, "manual", null, null, null, null)).method)
        val count = PlanFields.from(CheckInPlan("h", 3, "count", 4, 12, null, "页"))
        assertEquals(4, count.weeklyDays); assertEquals(12, count.quantity)
        val timed = PlanFields.from(CheckInPlan("h", 4, "timed", 5, null, 3661, null))
        assertEquals(3661, timed.duration); assertEquals(5, timed.weeklyDays)
        assertEquals(HabitHomeAction.Review, habitHomeAction(HabitSummary("h", "阅读"),
            HabitHomeCard(CheckInPlan("h", 5, "review", null, null, null, "次", 10))))
    }
}
