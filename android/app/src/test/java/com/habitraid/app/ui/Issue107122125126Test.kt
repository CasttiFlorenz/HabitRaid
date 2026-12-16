package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test

class Issue107122125126Test {
    private val habit = HabitSummary("habit-1", "reading")
    private val initial = CheckInPlan(habit.id, 1, "ManualConfirmation", null, null, null, null)

    @Test fun manualTimedPlanCreatesOnlyWhenSavedAndReadsBack() {
        val auth = FakeAuth()
        val habits = FakeHabits()
        val plans = FakePlans(initial)
        val model = model(auth, habits, plans)
        model.updateHabitName("reading")
        model.previewHabit()
        model.chooseManualConfiguration()
        assertTrue(model.habitForm.value.manualMode)
        assertEquals(0, habits.createCalls)

        model.saveCreatedHabitPlan("timed", 3, null, 1800, null)

        assertEquals(1, habits.createCalls)
        assertTrue(model.habitForm.value.saved)
        assertEquals("timed", plans.plan.method)
        assertEquals(3, plans.plan.weeklyTargetDays)
        assertEquals(1800, plans.plan.targetDurationSeconds)
        assertNull(plans.plan.targetCount)
        model.openHabit(habit)
        assertEquals(1800, model.habitDetail.value.plan?.targetDurationSeconds)
    }

    @Test fun planVersionConflictKeepsLoadedPlanForRetry() {
        val plans = FakePlans(initial.copy(method = "count", weeklyTargetDays = 3, targetCount = 5, unit = "页"))
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        plans.saveFailure = ApiFailure(409, "plan_version_conflict")

        model.savePlan("timed", 3, null, 1800, null)

        assertEquals(5, model.habitDetail.value.plan?.targetCount)
        assertTrue(model.habitDetail.value.message!!.contains("重新打开"))
    }

    @Test fun agentTimeoutKeepsManualFallbackAndNewRetryCanBeRejected() {
        val auth = FakeAuth()
        val plans = FakePlans(initial)
        val habits = FakeHabits()
        val model = model(auth, habits, plans)
        model.updateHabitName("reading")
        model.previewHabit()
        auth.agentFailure = ApiFailure(503, "model_timeout")
        model.requestAgentSuggestion()
        assertTrue(model.habitForm.value.manualMode)
        assertNull(model.habitForm.value.createdHabit)
        assertEquals(0, habits.createCalls)
        auth.agentFailure = null
        model.requestAgentSuggestion()
        assertNotEquals(auth.agentRequestIds[0], auth.agentRequestIds[1])
        assertNotNull(model.habitForm.value.agentSuggestion)
        model.decideAgentSuggestion(false)
        assertTrue(model.habitForm.value.manualMode)
        assertFalse(model.habitForm.value.saved)
        assertEquals(0, habits.createCalls)
        model.saveCreatedHabitPlan(3, 5, "页")
        assertTrue(model.habitForm.value.saved)
        assertEquals(1, habits.createCalls)
    }

    @Test fun leavingNameManualOrAgentPreviewDoesNotCreateAHabit() {
        val habits = FakeHabits()
        val model = model(FakeAuth(), habits, FakePlans(initial))
        model.updateHabitName("reading")
        model.previewHabit()
        model.clearHabitForm()
        model.updateHabitName("reading")
        model.previewHabit()
        model.chooseManualConfiguration()
        model.clearHabitForm()
        model.updateHabitName("reading")
        model.previewHabit()
        model.requestAgentSuggestion()
        assertNotNull(model.habitForm.value.agentSuggestion)
        model.clearHabitForm()
        assertEquals(0, habits.createCalls)
        assertNull(model.habitForm.value.createdHabit)
    }

    @Test fun acceptingAgentPreviewCreatesOnceAndSavesItsPlan() {
        val habits = FakeHabits()
        val plans = FakePlans(initial)
        val model = model(FakeAuth(), habits, plans)
        model.updateHabitName("reading")
        model.previewHabit()
        model.requestAgentSuggestion()
        assertEquals(0, habits.createCalls)
        model.decideAgentSuggestion(true)
        model.decideAgentSuggestion(true)
        assertEquals(1, habits.createCalls)
        assertTrue(model.habitForm.value.saved)
        assertEquals(5, plans.plan.targetCount)
        assertEquals(3, plans.plan.weeklyTargetDays)
        assertEquals("习惯和 Agent 方案已保存", model.habitForm.value.message)
    }

    @Test fun latePreviewAfterLeavingCannotRestoreAnUnsavedForm() {
        val auth = FakeAuth().apply { pendingPreview = CompletableDeferred() }
        val habits = FakeHabits()
        val model = model(auth, habits, FakePlans(initial))
        model.updateHabitName("reading")
        model.previewHabit()
        model.requestAgentSuggestion()
        model.clearHabitForm()
        auth.pendingPreview!!.complete(Unit)
        assertEquals("", model.habitForm.value.name)
        assertNull(model.habitForm.value.agentSuggestion)
        assertEquals(0, habits.createCalls)
    }

    @Test fun existingHabitCanPreviewAndRejectAgentDraftWithoutChangingPlan() {
        val auth = FakeAuth()
        val plans = FakePlans(initial.copy(method = "count", weeklyTargetDays = 3, targetCount = 5, unit = "页"))
        val model = model(auth, FakeHabits(), plans)
        model.openHabit(habit)
        model.requestHabitAgentSuggestion("晚上")
        assertNotNull(model.habitDetail.value.agentDraft)
        model.decideHabitAgentSuggestion(false)
        assertNull(model.habitDetail.value.agentDraft)
        assertEquals(5, model.habitDetail.value.plan?.targetCount)
        assertTrue(model.habitDetail.value.message!!.contains("手动编辑"))
    }

    @Test fun profileLoadingFailureAndSessionChangeDoNotMixAccounts() {
        val auth = FakeAuth()
        val model = model(auth, FakeHabits(), FakePlans(initial))
        auth.showcase = ProfileShowcase("a@example.com", "小安", level = 2)
        model.refreshProfile()
        assertEquals("小安", model.state.value.showcase?.nickname)
        auth.profileFailure = ApiFailure(500)
        model.refreshProfile()
        assertEquals("读取资料失败，请重试", model.state.value.message)
        auth.profileFailure = ApiFailure(401)
        model.refreshProfile()
        assertNull(model.state.value.showcase)
        assertNull(model.state.value.email)
        auth.profileFailure = null
        auth.showcase = ProfileShowcase("b@example.com", "小明")
        model.login("b@example.com", "password123")
        model.refreshProfile()
        assertEquals("小明", model.state.value.showcase?.nickname)
    }

    @Test fun profileUpdateReadsServerResultAndFailureLeavesCurrentProfile() {
        val auth = FakeAuth()
        val model = model(auth, FakeHabits(), FakePlans(initial))
        model.refreshProfile()
        auth.updateFailure = ApiFailure(409, "nickname_taken")
        model.updateProfile("已占用", "", "UTC")
        assertEquals("昵称已被使用", model.state.value.message)
        assertNull(model.state.value.showcase?.nickname)
        auth.updateFailure = null
        model.updateProfile("新昵称", "", "Asia/Shanghai")
        assertEquals("新昵称", model.state.value.showcase?.nickname)
        assertEquals("Asia/Shanghai", model.state.value.showcase?.timeZone)
    }

    @Test fun countRetryUsesSameRequestIdAndOldResponseCannotRestoreLoggedOutState() {
        val plans = FakePlans(initial.copy(method = "count", weeklyTargetDays = 3, targetCount = 5, unit = "页"))
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        plans.submitFailure = IOException("offline")
        model.submitCheckIn(5)
        assertEquals("网络不可用，请检查后端服务", model.habitDetail.value.message)
        plans.submitFailure = null
        model.submitCheckIn(5)
        assertEquals(plans.submitIds[0], plans.submitIds[1])
        assertEquals(7L, model.habitDetail.value.actionPointBalance)

        plans.pendingSubmit = CompletableDeferred()
        model.submitCheckIn(5)
        model.signOut()
        plans.pendingSubmit!!.complete(Unit)
        assertNull(model.habitDetail.value.habit)
        assertNull(model.state.value.email)
    }

    @Test fun historyKeepsHistoricalPlanAndWithdrawalUsesServerBalance() {
        val plans = FakePlans(initial.copy(method = "count", weeklyTargetDays = 3, targetCount = 5, unit = "页"))
        val oldPlan = CheckInPlanSnapshot(2, "Count", 3, 5, null, "页")
        plans.history = listOf(CheckInRecord("record-1", habit.id, "Valid", 5, 1, 7,
            "2026-12-14", oldPlan))
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        model.loadHistory()
        assertEquals(oldPlan, model.habitDetail.value.history.single().plan)
        assertEquals(7L, model.habitDetail.value.actionPointBalance)

        plans.withdrawFailure = ApiFailure(409, "check_in_already_settled")
        model.withdrawCheckIn(model.habitDetail.value.history.single())
        assertEquals("Valid", model.habitDetail.value.history.single().status)
        assertTrue(model.habitDetail.value.message!!.contains("已结算"))
        plans.withdrawFailure = null
        model.withdrawCheckIn(model.habitDetail.value.history.single())
        assertEquals("Withdrawn", model.habitDetail.value.history.single().status)
        assertEquals(oldPlan, model.habitDetail.value.history.single().plan)
        assertEquals(6L, model.habitDetail.value.actionPointBalance)
        assertEquals(0, model.habitDetail.value.progress?.achievedDays)
    }

    @Test fun reopeningReadsPendingDraftAndLedgerPagesFromServer() {
        val auth = FakeAuth()
        val plans = FakePlans(initial)
        val model = model(auth, FakeHabits(), plans)
        model.openHabit(habit)
        assertNull(model.habitDetail.value.agentDraft)
        model.closeHabit()
        auth.pendingDraft = kotlinx.coroutines.runBlocking {
            auth.generateAgentDraft("token", habit.id, UUID.randomUUID(), "reading", null, null, null)
        }
        model.openHabit(habit)
        assertEquals(auth.pendingDraft, model.habitDetail.value.agentDraft)
        model.loadHistory()
        assertEquals(listOf("ledger-1"), model.habitDetail.value.ledger!!.items.map { it.id })
        plans.ledgerFailure = ApiFailure(500)
        model.loadMoreLedger()
        assertEquals(1, model.habitDetail.value.ledger!!.page)
        plans.ledgerFailure = null
        model.loadMoreLedger()
        assertEquals(listOf("ledger-1", "ledger-2"), model.habitDetail.value.ledger!!.items.map { it.id })
        assertFalse(model.habitDetail.value.ledger!!.hasMore)
        model.signOut()
        assertNull(model.habitDetail.value.ledger)
        assertNull(model.habitDetail.value.agentDraft)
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
            preferences: String?, preferredMethod: String?, unit: String?): AgentRecommendation {
            pendingPreview?.await()
            return generateAgentDraft(token, "", requestId, goal, preferences, preferredMethod, unit).recommendation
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
        override suspend fun updateProfile(accessToken: String, nickname: String?, avatar: String?, timeZone: String) {
            updateFailure?.let { throw it }
            showcase = showcase.copy(nickname = nickname, avatar = avatar, timeZone = timeZone)
        }
        override suspend fun generateAgentDraft(token: String, habitId: String, requestId: UUID,
            goal: String, preferences: String?, preferredMethod: String?, unit: String?): AgentDraft {
            agentRequestIds += requestId
            agentFailure?.let { throw it }
            return AgentDraft("draft-1", habitId, 1, "PendingConfirmation",
                AgentRecommendation("count", 3, 5, null, "页", "完成 5 页", "无", "晚上", "适量", "容易坚持"))
        }
        override suspend fun decideAgentDraft(token: String, draft: AgentDraft, requestId: UUID,
            confirm: Boolean) = if (confirm) "Confirmed" else "Rejected"
        override suspend fun logout(accessToken: String) = Unit
    }

    private inner class FakeHabits : HabitRepository {
        var createCalls = 0
        override suspend fun createHabit(accessToken: String, name: String, requestId: UUID) { createCalls++ }
        override suspend fun createHabitAndReturn(accessToken: String, name: String, requestId: UUID): HabitSummary {
            createCalls++
            return habit
        }
        override suspend fun listHabits(accessToken: String) = listOf(habit)
    }

    private inner class FakePlans(var plan: CheckInPlan) : HabitPlanRepository {
        var saveFailure: ApiFailure? = null
        var submitFailure: IOException? = null
        var withdrawFailure: ApiFailure? = null
        var pendingSubmit: CompletableDeferred<Unit>? = null
        val submitIds = mutableListOf<UUID>()
        var history = emptyList<CheckInRecord>()
        var balance = 7L
        var ledgerFailure: ApiFailure? = null
        override suspend fun actionPointLedger(token: String, page: Int, pageSize: Int): ActionPointLedgerPage {
            ledgerFailure?.let { throw it }
            return ActionPointLedgerPage(listOf(ActionPointEntry("ledger-$page", null, "Credit", 1,
                "CheckIn", "2026-12-15T00:00:00Z", 1)), page, 1, 2, page == 1)
        }
        var progress = WeeklyProgress(1, 3, false, true)
        override suspend fun getPlan(token: String, habitId: String) = plan
        override suspend fun savePlan(token: String, habitId: String, plan: CheckInPlan): CheckInPlan {
            saveFailure?.let { throw it }
            this.plan = plan.copy(version = plan.version + 1)
            return this.plan
        }
        override suspend fun weeklyProgress(token: String, habitId: String) = progress
        override suspend fun submitCheckIn(token: String, habitId: String, plan: CheckInPlan,
            count: Int, requestId: UUID): CheckInRecord {
            submitIds += requestId
            pendingSubmit?.await()
            submitFailure?.let { throw it }
            return CheckInRecord("record-1", habitId, "Valid", count, 1, 7)
        }
        override suspend fun startTimer(token: String, habitId: String, plan: CheckInPlan, requestId: UUID): CheckInTimer =
            CheckInTimer("timer-1", habitId, plan.version, "Running", 1, 0, null)
        override suspend fun currentTimer(token: String, habitId: String): CheckInTimer =
            CheckInTimer("timer-1", habitId, plan.version, "Running", 1, 0, null)
        override suspend fun changeTimer(token: String, habitId: String, timer: CheckInTimer, action: String) = timer
        override suspend fun submitTimedCheckIn(token: String, habitId: String, plan: CheckInPlan,
            timer: CheckInTimer, requestId: UUID) = CheckInRecord("record-1", habitId, "Valid", 1800, 1, 7)
        override suspend fun listCheckIns(token: String, habitId: String, page: Int) = history
        override suspend fun withdrawCheckIn(token: String, id: String): CheckInRecord {
            withdrawFailure?.let { throw it }
            progress = WeeklyProgress(0, 3, false, false)
            balance = 6
            return CheckInRecord(id, "", "Withdrawn", null, -1, 6)
        }
        override suspend fun actionPointBalance(token: String) = balance
    }
}
