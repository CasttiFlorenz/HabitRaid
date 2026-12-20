package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test

class Issue166167Test {
    private val habit = HabitSummary("habit-1", "reading")
    private val initial = CheckInPlan(habit.id, 1, "count", 3, 5, null, "页")

    @Test fun countIncrementsOnceAndOnlyFinishesAtDailyGoal() {
        val plans = FakePlans(initial.copy(targetCount = 2)).apply { increments = 0 }
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        assertEquals(0, model.habitDetail.value.todayCount)
        model.submitCheckIn()
        val partial = model.habitDetail.value
        assertEquals(1, partial.todayCount)
        assertEquals(false, partial.progress?.todayAchieved)
        assertTrue(partial.history.isEmpty())
        assertNull(partial.successfulCheckIn)
        assertNull(partial.pendingCheckInRequestId)
        assertTrue(model.habitList.value.recentAwards.isEmpty())
        model.closeHabit()
        assertEquals(1, model.habitList.value.cards[habit.id]?.todayCount)
        model.openHabit(habit)
        assertEquals(1, model.habitDetail.value.todayCount)
        model.submitCheckIn()
        model.submitCheckIn()
        assertEquals(2, plans.submitIds.distinct().size)
        assertEquals(2, plans.submitIds.size)
        assertEquals(true, model.habitDetail.value.progress?.todayAchieved)
        assertEquals(1, model.habitDetail.value.progress?.achievedDays)
        assertEquals(1, model.habitDetail.value.history.single().pointsAwarded)
    }

    @Test fun percentageUsesSameBoundsForBothMethods() {
        assertEquals(0, todayPercent(0, 2))
        assertEquals(50, todayPercent(1, 2))
        assertEquals(50, todayPercent(900, 1800))
        assertEquals(99, todayPercent(99999, 100000))
        assertEquals(100, todayPercent(1801, 1800))
    }

    @Test fun homeCardUsesPlanProgressAndTimerState() {
        val configured = habit.copy(currentPlan = PlanReference("plan-1", 1))
        val waiting = WeeklyProgress(0, 3, false, false)
        assertEquals(HabitHomeAction.Review, habitHomeAction(habit, null))
        assertEquals(HabitHomeAction.Configure, habitHomeAction(habit,
            HabitHomeCard(initial.copy(weeklyTargetDays = null))))
        assertEquals(HabitHomeAction.Count, habitHomeAction(configured, HabitHomeCard(initial, waiting)))
        val timed = initial.copy(method = "timed", targetDurationSeconds = 120)
        assertEquals(HabitHomeAction.StartTimer, habitHomeAction(configured,
            HabitHomeCard(timed, waiting, timerLookup = TimerLookup.Ready)))
        assertEquals(HabitHomeAction.ContinueTimer, habitHomeAction(configured,
            HabitHomeCard(timed, waiting, CheckInTimer("timer", habit.id, 1, "Paused", 2, 60, null), TimerLookup.Ready)))
        assertEquals(HabitHomeAction.Completed, habitHomeAction(configured,
            HabitHomeCard(timed, waiting.copy(todayAchieved = true))))
    }

    @Test fun savedPlanAppearsOnHomeWhenHabitListHasNoPlanReference() {
        val plans = FakePlans(initial.copy(weeklyTargetDays = null, targetCount = null)).apply {
            progress = WeeklyProgress(0, 3, false, false)
        }
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.refreshHabits()
        val listed = model.habitList.value.items.single()
        assertNull(listed.currentPlan)
        assertEquals(HabitHomeAction.Configure,
            habitHomeAction(listed, model.habitList.value.cards[habit.id]))
        model.openHabit(listed)
        model.savePlan("count", 3, 5, null)
        model.closeHabit()
        assertNull(model.habitList.value.items.single().currentPlan)
        assertEquals(HabitHomeAction.Count,
            habitHomeAction(model.habitList.value.items.single(), model.habitList.value.cards[habit.id]))
    }

    @Test fun acceptedCheckInShowsSeparateAwardAndBalanceAfterReturningHome() {
        val habits = FakeHabits()
        val plans = FakePlans(initial).apply { progress = WeeklyProgress(0, 3, false, false) }
        val model = model(FakeAuth(), habits, plans)
        model.refreshHabits()
        assertEquals(HabitHomeAction.Count,
            habitHomeAction(model.habitList.value.items.single(), model.habitList.value.cards[habit.id]))
        model.openHabit(habit)
        model.submitCheckIn()
        model.submitCheckIn()
        assertEquals(1, plans.submitIds.size)
        assertEquals(1, model.habitDetail.value.successfulCheckIn?.pointsAwarded)
        plans.progress = WeeklyProgress(1, 3, false, true)
        model.closeHabit()
        assertEquals(HabitHomeAction.Completed,
            habitHomeAction(model.habitList.value.items.single(), model.habitList.value.cards[habit.id]))
        assertEquals(1, model.habitList.value.recentAwards[habit.id])
        assertEquals(7L, model.habitList.value.actionPointBalance)
    }

    @Test fun pausedTimerKeepsElapsedSecondsAcrossHomeNavigation() {
        val habits = FakeHabits()
        val plans = FakePlans(initial.copy(method = "timed", targetDurationSeconds = 120)).apply {
            progress = WeeklyProgress(0, 3, false, false)
        }
        val model = model(FakeAuth(), habits, plans)
        model.openHabit(habit)
        model.changeTimer("pause")
        assertEquals("Paused", model.habitDetail.value.timer?.status)
        assertEquals(30, model.habitDetail.value.timer?.elapsedSeconds)
        model.closeHabit()
        assertEquals(HabitHomeAction.ContinueTimer,
            habitHomeAction(model.habitList.value.items.single(), model.habitList.value.cards[habit.id]))
        model.openHabit(habit)
        assertEquals(30, model.habitDetail.value.timer?.elapsedSeconds)
        model.changeTimer("resume")
        assertEquals("Running", model.habitDetail.value.timer?.status)
        assertEquals(30, model.habitDetail.value.timer?.elapsedSeconds)
    }

    @Test fun countdownUsesPlanSecondsAndIgnoresStaleOrPausedTimers() {
        val plan = initial.copy(method = "timed", targetDurationSeconds = 90)
        val timer = CheckInTimer("timer", habit.id, 1, "Running", 2, 30, null)
        assertEquals("01:30", remainingClock(90, 0))
        assertEquals("00:00", remainingClock(90, 91))
        assertEquals("1440:00", remainingClock(86400, 0))
        assertEquals(60000L, timerDelayMillis(plan, timer))
        assertNull(timerDelayMillis(plan, timer.copy(status = "Paused")))
        assertNull(timerDelayMillis(plan, timer.copy(planVersion = 2)))
        assertNull(timerDelayMillis(plan, timer.copy(habitId = "other")))
        assertEquals(0L, timerDelayMillis(plan, timer.copy(status = "Paused", elapsedSeconds = 90)))
        assertEquals(timerRequestId(timer), timerRequestId(timer.copy(elapsedSeconds = 91)))
    }

    @Test fun reachedServerSnapshotChecksInWithoutTapping() = kotlinx.coroutines.runBlocking {
        val plans = FakePlans(initial.copy(method = "timed", targetDurationSeconds = 90)).apply {
            progress = WeeklyProgress(0, 3, false, false)
            timerValue = timerValue.copy(elapsedSeconds = 90)
        }
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        kotlinx.coroutines.withTimeout(3000) {
            while (model.habitDetail.value.successfulCheckIn == null) kotlinx.coroutines.delay(10)
        }
        assertEquals(listOf(timerRequestId(plans.timerValue)), plans.submitIds)
        assertNull(model.habitDetail.value.timer)
    }

    private fun dueTimer() = FakePlans(initial.copy(method = "timed", targetDurationSeconds = 60)).apply {
        progress = WeeklyProgress(0, 3, false, false)
        timerValue = timerValue.copy(elapsedSeconds = 60)
    }

    @Test fun failedAutomaticSubmissionRequiresExplicitRetry() = kotlinx.coroutines.runBlocking {
        for (error in listOf(ApiFailure(429), org.json.JSONException("malformed"))) {
            val plans = dueTimer().apply { submitFailure = error }
            val model = model(FakeAuth(), FakeHabits(), plans)
            model.refreshHabits()
            kotlinx.coroutines.withTimeout(3000) {
                while (model.habitList.value.message?.contains("同步失败") != true) kotlinx.coroutines.delay(10)
            }
            model.refreshHabits()
            model.openHabit(habit)
            kotlinx.coroutines.delay(60)
            assertEquals(1, plans.submitIds.size)
            assertEquals(plans.submitIds.single(), model.habitDetail.value.pendingCheckInRequestId)
            plans.submitFailure = null
            model.submitTimedCheckIn()
            assertEquals(2, plans.submitIds.size)
            assertEquals(1, plans.submitIds.distinct().size)
            assertNotNull(model.habitDetail.value.successfulCheckIn)
        }
    }

    @Test fun malformedReceiptThenMissingTimerReconcilesProgressAndBalance() {
        val plans = dueTimer().apply {
            timerValue = timerValue.copy(elapsedSeconds = 59, status = "Paused")
            submitFailure = org.json.JSONException("receipt")
        }
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        model.submitTimedCheckIn()
        assertFalse(model.habitDetail.value.busy)
        assertNotNull(model.habitDetail.value.pendingCheckInRequestId)
        plans.timerFailure = ApiFailure(404, "timer_not_found")
        plans.progress = WeeklyProgress(1, 3, false, true)
        plans.balance = 12
        plans.progressFailure = IOException()
        model.onForeground()
        assertEquals(TimerLookup.Failed, model.habitDetail.value.timerLookup)
        plans.progressFailure = null
        model.refreshTimer()
        assertEquals(true, model.habitDetail.value.progress?.todayAchieved)
        assertEquals(12L, model.habitDetail.value.actionPointBalance)
        assertNull(model.habitDetail.value.pendingCheckInRequestId)
        model.startTimer()
        assertEquals(0, plans.starts)
        assertEquals(1, plans.submitIds.size)
    }

    @Test fun logoutFailureRearmsDeadlineAndSuccessfulLogoutCancelsIt() = kotlinx.coroutines.runBlocking {
        for (failed in listOf(false, true)) {
            val plans = dueTimer().apply { timerValue = timerValue.copy(elapsedSeconds = 59) }
            val model = model(FakeAuth().apply { logoutError = failed }, FakeHabits(), plans)
            model.openHabit(habit)
            model.signOut()
            kotlinx.coroutines.delay(1250)
            assertEquals(if (failed) 1 else 0, plans.submitIds.size)
        }
    }

    @Test fun timedTargetFailureRetainsTimerForContinuation() {
        val plans = FakePlans(initial.copy(method = "timed", targetDurationSeconds = 120)).apply {
            progress = WeeklyProgress(0, 3, false, false)
            submitApiFailure = ApiFailure(422, "check_in_target_not_met")
        }
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        model.submitTimedCheckIn()
        assertEquals("计时尚未达标，请重新同步", model.habitDetail.value.message)
        assertEquals(30, model.habitDetail.value.timer?.elapsedSeconds)
        assertEquals("Running", model.habitDetail.value.timer?.status)
        assertNull(model.habitDetail.value.successfulCheckIn)
    }

    @Test fun countReplayUsesCurrentBalanceAndSameRequest() = replay(false)
    @Test fun timedReplayUsesCurrentBalanceAndSameRequest() = replay(true)
    private fun replay(timed: Boolean) {
        val plans = FakePlans(initial.copy(method = if (timed) "timed" else "count"))
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        plans.submitFailure = IOException("response lost")
        fun submit() { if (timed) model.submitTimedCheckIn() else model.submitCheckIn() }
        submit()
        val id = model.habitDetail.value.pendingCheckInRequestId
        plans.balance = 9
        plans.submitFailure = null
        submit()
        assertEquals(listOf(id, id), plans.submitIds)
        assertEquals(9L, model.habitDetail.value.actionPointBalance)
        assertEquals(1, model.habitDetail.value.history.single().pointsAwarded)
        assertNull(model.habitDetail.value.pendingCheckInRequestId)
    }
    @Test fun countBalanceRetryDoesNotSubmitAgain() = balanceRetry(false)
    @Test fun timedBalanceRetryDoesNotSubmitAgain() = balanceRetry(true)
    private fun balanceRetry(timed: Boolean) {
        val plans = FakePlans(initial.copy(method = if (timed) "timed" else "count"))
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        plans.balanceFailure = ApiFailure(500)
        if (timed) model.submitTimedCheckIn() else model.submitCheckIn()
        assertTrue(model.habitDetail.value.balancePending)
        assertNull(model.habitDetail.value.actionPointBalance)
        assertNull(model.habitDetail.value.pendingCheckInRequestId)
        assertEquals(1, model.habitDetail.value.history.size)
        plans.balanceFailure = null
        plans.balance = 11
        if (timed) model.submitTimedCheckIn() else model.submitCheckIn()
        assertEquals(1, plans.submitIds.size)
        assertEquals(11L, model.habitDetail.value.actionPointBalance)
        assertFalse(model.habitDetail.value.balancePending)
    }
    @Test fun progressFailureStillCommitsAcceptedCheckIn() {
        val plans = FakePlans(initial)
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        plans.progressFailure = IOException()
        model.submitCheckIn()
        assertNull(model.habitDetail.value.pendingCheckInRequestId)
        assertEquals(1, model.habitDetail.value.history.size)
        assertEquals(7L, model.habitDetail.value.actionPointBalance)
    }
    @Test fun foregroundRequeriesServerTimerWithoutStartingAnother() {
        val plans = FakePlans(initial.copy(method = "timed"))
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        plans.timerValue = plans.timerValue.copy(status = "Paused", elapsedSeconds = 90, stateVersion = 2)
        model.onBackground()
        model.onForeground()
        assertEquals("Paused", model.habitDetail.value.timer!!.status)
        assertEquals(90, model.habitDetail.value.timer!!.elapsedSeconds)
        assertEquals(0, plans.starts)
    }
    @Test fun timerErrorsPreserveKnownTimerAndRecoveryReadsSameId() {
        for (failure in listOf(ApiFailure(500), ApiFailure(404, "habit_not_found"), IOException())) {
            val plans = FakePlans(initial.copy(method = "timed"))
            val model = model(FakeAuth(), FakeHabits(), plans)
            model.openHabit(habit)
            val timer = model.habitDetail.value.timer
            plans.timerFailure = failure
            model.refreshTimer()
            assertEquals(timer, model.habitDetail.value.timer)
            assertEquals(TimerLookup.Failed, model.habitDetail.value.timerLookup)
            model.startTimer()
            assertEquals(0, plans.starts)
            plans.timerFailure = null
            plans.timerValue = plans.timerValue.copy(status = "Paused", elapsedSeconds = 60, stateVersion = 2)
            model.refreshTimer()
            assertEquals(timer!!.id, model.habitDetail.value.timer!!.id)
            assertEquals(60, model.habitDetail.value.timer!!.elapsedSeconds)
            assertEquals("Paused", model.habitDetail.value.timer!!.status)
        }
    }
    @Test fun firstLoadFailureBlocksStartUntilDefiniteNotFound() {
        for (failure in listOf(ApiFailure(500), ApiFailure(404), IOException())) {
            val plans = FakePlans(initial.copy(method = "timed")).apply {
                timerFailure = failure
                progress = WeeklyProgress(0, 3, false, false)
            }
            val model = model(FakeAuth(), FakeHabits(), plans)
            model.openHabit(habit)
            assertNotNull(model.habitDetail.value.plan)
            assertEquals(TimerLookup.Failed, model.habitDetail.value.timerLookup)
            model.startTimer()
            assertEquals(0, plans.starts)
            plans.timerFailure = ApiFailure(404, "timer_not_found")
            model.refreshTimer()
            assertEquals(TimerLookup.Ready, model.habitDetail.value.timerLookup)
            model.startTimer()
            assertEquals(1, plans.starts)
        }
    }
    @Test fun firstLoadOfflineRecoversExistingTimerWithoutStartingAnother() {
        val plans = FakePlans(initial.copy(method = "timed")).apply { timerFailure = IOException() }
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        model.startTimer()
        assertEquals(0, plans.starts)
        plans.timerFailure = null
        model.refreshTimer()
        assertEquals(plans.timerValue, model.habitDetail.value.timer)
        assertEquals(TimerLookup.Ready, model.habitDetail.value.timerLookup)
        model.startTimer()
        assertEquals(0, plans.starts)
    }
    @Test fun balanceOfflineRetryKeepsAcceptedRecord() {
        val plans = FakePlans(initial)
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        plans.balanceFailure = IOException()
        model.submitCheckIn()
        assertTrue(model.habitDetail.value.balancePending)
        assertEquals(1, model.habitDetail.value.history.size)
        plans.balanceFailure = null
        model.refreshActionPointBalance()
        assertEquals(1, plans.submitIds.size)
        assertEquals(7L, model.habitDetail.value.actionPointBalance)
    }
    @Test fun timerUnauthorizedClearsSession() {
        val plans = FakePlans(initial.copy(method = "timed"))
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        plans.timerFailure = ApiFailure(401)
        model.refreshTimer()
        assertNull(model.habitDetail.value.habit)
    }
    @Test fun reopeningQueriesLatestBalance() {
        val plans = FakePlans(initial)
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        model.closeHabit()
        plans.balance = 42
        model.openHabit(habit)
        assertEquals(42L, model.habitDetail.value.actionPointBalance)
    }
    private fun model(auth: FakeAuth, habits: FakeHabits, plans: FakePlans) =
        HomeViewModel(auth, CoroutineScope(Dispatchers.Unconfined), habits, planRepository = plans).also {
            it.login("a@example.com", "password123")
        }

    private class FakeAuth : AuthRepository, AgentRepository {
        var showcase = ProfileShowcase("a@example.com")
        var profileFailure: ApiFailure? = null
        var updateFailure: ApiFailure? = null
        var agentFailure: ApiFailure? = null
        var pendingDraft: AgentDraft? = null
        var pendingPreview: CompletableDeferred<Unit>? = null
        override suspend fun previewAgentPlan(token: String, requestId: UUID, goal: String,
            preferences: String?, preferredMethod: String?): AgentRecommendation {
            pendingPreview?.await()
            return generateAgentDraft(token, "", requestId, goal, preferences, preferredMethod).recommendation
        }
        override suspend fun pendingAgentDraft(token: String, habitId: String) = pendingDraft
        val agentRequestIds = mutableListOf<UUID>()
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String) = AuthSession(email, "test-token")
        override suspend fun currentAccount(accessToken: String) = showcase.email
        override suspend fun profileShowcase(accessToken: String): ProfileShowcase {
            profileFailure?.let { throw it }
            return showcase
        }
        override suspend fun updateProfile(accessToken: String, nickname: String?, avatar: String?) {
            updateFailure?.let { throw it }
            showcase = showcase.copy(nickname = nickname, avatar = avatar)
        }
        override suspend fun generateAgentDraft(token: String, habitId: String, requestId: UUID,
            goal: String, preferences: String?, preferredMethod: String?): AgentDraft {
            agentRequestIds += requestId
            agentFailure?.let { throw it }
            return AgentDraft("draft-1", habitId, 1, "PendingConfirmation",
                AgentRecommendation("count", 3, 5, null, "页", "完成 5 页", "无", "晚上", "适量", "容易坚持"))
        }
        override suspend fun decideAgentDraft(token: String, draft: AgentDraft, requestId: UUID,
            confirm: Boolean) = if (confirm) "Confirmed" else "Rejected"
        var logoutError = false
        override suspend fun logout(accessToken: String) {
            if (logoutError) throw IOException()
        }
    }

    private inner class FakeHabits : HabitRepository {
        var createCalls = 0
        var shownPlan: PlanReference? = null
        override suspend fun createHabit(accessToken: String, name: String, requestId: UUID) { createCalls++ }
        override suspend fun createHabitAndReturn(accessToken: String, name: String, requestId: UUID): HabitSummary {
            createCalls++
            return habit
        }
        override suspend fun listHabits(accessToken: String) = listOf(habit.copy(currentPlan = shownPlan))
    }

    private inner class FakePlans(var plan: CheckInPlan) : HabitPlanRepository {
        var timerFailure: Exception? = null
        var balanceFailure: Exception? = null
        var progressFailure: Exception? = null
        var timerValue = CheckInTimer("timer-1", habit.id, 1, "Running", 1, 30, null)
        var starts = 0
        var saveFailure: ApiFailure? = null
        var submitFailure: Exception? = null
        var submitApiFailure: ApiFailure? = null
        var pendingSubmit: CompletableDeferred<Unit>? = null
        var increments: Int? = null
        override suspend fun todayProgress(token: String) = increments?.let {
            listOf(TodayProgress(habit.id, plan.version, it, 2, it == 2, "2026-12-20"))
        }.orEmpty()
        val submitIds = mutableListOf<UUID>()
        var history = emptyList<CheckInRecord>()
        var balance = 7L
        var ledgerFailure: ApiFailure? = null
        override suspend fun actionPointLedger(token: String, page: Int, pageSize: Int): ActionPointLedgerPage {
            ledgerFailure?.let { throw it }
            return ActionPointLedgerPage(listOf(ActionPointEntry("ledger-$page", null, "Credit", 1,
                "CheckIn", "2026-12-15T00:00:00Z", 1)), page, 1, 2, page == 1)
        }
        var progress = WeeklyProgress(0, 3, false, false)
        override suspend fun getPlan(token: String, habitId: String) = plan
        override suspend fun savePlan(token: String, habitId: String, plan: CheckInPlan): CheckInPlan {
            saveFailure?.let { throw it }
            this.plan = plan.copy(version = plan.version + 1)
            return this.plan
        }
        override suspend fun weeklyProgress(token: String, habitId: String): WeeklyProgress { progressFailure?.let { throw it }; return progress }
        override suspend fun submitCheckIn(token: String, habitId: String, plan: CheckInPlan,
            count: Int, requestId: UUID): CheckInRecord {
            submitIds += requestId
            pendingSubmit?.await()
            submitApiFailure?.let { throw it }
            submitFailure?.let { throw it }
            increments?.let {
                assertEquals(1, count)
                increments = it + 1
                if (it == 0) return CheckInRecord("partial", habitId, "InProgress", 1, 0, 6)
                progress = WeeklyProgress(1, 3, false, true)
            }
            return CheckInRecord("record-1", habitId, "Valid", increments ?: count, 1, 7)
        }
        override suspend fun startTimer(token: String, habitId: String, plan: CheckInPlan, requestId: UUID): CheckInTimer { starts++; return timerValue }
        override suspend fun currentTimer(token: String, habitId: String): CheckInTimer { timerFailure?.let { throw it }; return timerValue }
        override suspend fun changeTimer(token: String, habitId: String, timer: CheckInTimer, action: String): CheckInTimer {
            timerValue = timer.copy(status = if (action == "pause") "Paused" else "Running",
                stateVersion = timer.stateVersion + 1)
            return timerValue
        }
        override suspend fun submitTimedCheckIn(token: String, habitId: String, plan: CheckInPlan,
            timer: CheckInTimer, requestId: UUID): CheckInRecord = submitCheckIn(token, habitId, plan, 1800, requestId)
        override suspend fun listCheckIns(token: String, habitId: String, page: Int) = history
        override suspend fun actionPointBalance(token: String): Long { balanceFailure?.let { throw it }; return balance }
    }
}
