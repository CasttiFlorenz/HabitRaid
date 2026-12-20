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

    @Test fun planFieldsPreserveSecondsAndRejectOverflow() {
        val timed = PlanFields.from(initial.copy(method = "timed", targetDurationSeconds = 3691))
        assertEquals(listOf("1", "1", "31"), listOf(timed.hours, timed.minutes, timed.seconds))
        assertEquals(3691, timed.duration)
        assertNull(timed.quantity)
        val minimum = timed.copy(hours = "", minutes = "1", seconds = "0")
        assertEquals(60, minimum.duration)
        assertFalse(minimum.copy(minutes = "0", seconds = "59").valid)
        val maximum = timed.copy(hours = "24", minutes = "0", seconds = "")
        assertEquals(86400, maximum.duration)
        for (bad in listOf(maximum.copy(seconds = "1"), minimum.copy(hours = "999999999999"),
                minimum.copy(minutes = "60"), minimum.copy(seconds = "-1"), minimum.copy(seconds = "60"))) {
            assertFalse(bad.valid)
        }
    }

    @Test fun createFromFieldsDoesNotRequirePreviewAndValidatesBeforeWriting() {
        val habits = FakeHabits()
        val plans = FakePlans(initial)
        val model = model(FakeAuth(), habits, plans)
        model.updateHabitName("读")
        model.saveNewFields(PlanFields())
        model.updateHabitName("读书")
        for (bad in listOf(PlanFields(days = "8"), PlanFields(days = "0"),
                PlanFields(count = "0"), PlanFields(count = "100001"))) model.saveNewFields(bad)
        assertEquals(0, habits.createCalls)
        model.saveNewFields(PlanFields(days = "1", count = "100000"))
        assertEquals(1, habits.createCalls)
        assertNull(plans.plan.unit)
        assertEquals(100000, plans.plan.targetCount)
        assertNull(plans.plan.targetDurationSeconds)
    }

    @Test fun previewIsEditableAndDoesNotWriteUntilSave() {
        val habits = FakeHabits()
        val plans = FakePlans(initial)
        val model = model(FakeAuth(), habits, plans)
        model.updateHabitName("通勤阅读")
        model.previewHabit()
        model.requestAgentSuggestion("每天五页")
        val form = model.habitForm.value
        assertNotNull(form.suggestionKey)
        assertNull(form.message)
        val filled = PlanFields().fill(form.agentSuggestion!!)
        assertEquals(0, habits.createCalls)
        model.saveNewFields(filled.copy(count = "12", days = "5"))
        assertEquals(12, plans.plan.targetCount)
        assertEquals(5, plans.plan.weeklyTargetDays)
        assertNull(plans.plan.unit)
    }

    @Test fun editedAdviceUsesVersionedSaveAndUnchangedAdviceConfirms() {
        for (edit in listOf(true, false)) {
            val auth = FakeAuth()
            val plans = FakePlans(initial)
            val model = model(auth, FakeHabits(), plans)
            model.openHabit(habit)
            model.requestHabitAgentSuggestion("通勤")
            val filled = PlanFields().fill(model.habitDetail.value.agentDraft!!.recommendation)
            model.saveEditedFields(if (edit) filled.copy(method = "timed", minutes = "1", seconds = "30") else filled)
            if (edit) {
                assertTrue(auth.decisions.isEmpty())
                assertEquals(2, plans.plan.version)
                assertEquals(90, plans.plan.targetDurationSeconds)
                assertNull(plans.plan.unit)
            } else {
                assertTrue(auth.decisions.single().second)
            }
            assertNull(model.habitDetail.value.agentDraft)
        }
    }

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

        model.saveCreatedHabitPlan("timed", 3, null, 1800)

        assertEquals(1, habits.createCalls)
        assertTrue(model.habitForm.value.saved)
        assertEquals("timed", plans.plan.method)
        assertEquals(3, plans.plan.weeklyTargetDays)
        assertEquals(1800, plans.plan.targetDurationSeconds)
        assertNull(plans.plan.targetCount)
        model.openHabit(habit)
        assertEquals(1800, model.habitDetail.value.plan?.targetDurationSeconds)
    }

    @Test fun stalePlanUnauthorizedDoesNotLogOutNewAccount() {
        val plans = FakePlans(initial)
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        val gate = CompletableDeferred<Unit>()
        plans.pendingSave = gate
        plans.saveFailure = ApiFailure(401)
        model.savePlan("timed", 3, null, 90)
        assertTrue(model.habitDetail.value.busy)
        model.signOut()
        model.login("b@example.com", "password123")
        assertEquals("b@example.com", model.state.value.email)
        gate.complete(Unit)
        assertEquals("b@example.com", model.state.value.email)
        assertNull(model.habitDetail.value.habit)
    }

    @Test fun manualPlanChangeRefreshesProgressAndReplacesPreviousTimerState() {
        val plans = FakePlans(initial)
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        plans.progress = WeeklyProgress(2, 5, false, false)
        model.savePlan("timed", 5, null, 90)
        val timed = model.habitDetail.value
        assertEquals(plans.progress, timed.progress)
        assertEquals(TimerLookup.Ready, timed.timerLookup)
        assertEquals(2, timed.timer?.planVersion)
        plans.progress = WeeklyProgress(2, 2, true, false)
        model.savePlan("count", 2, 3, null)
        val counted = model.habitDetail.value
        assertEquals(plans.progress, counted.progress)
        assertNull(counted.timer)
        assertEquals(TimerLookup.Unknown, counted.timerLookup)
        assertFalse(counted.busy)
    }

    @Test fun failedProgressReadKeepsSavedVersionAndDropsOldProgress() {
        val plans = FakePlans(initial)
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        plans.progressFailure = IOException()
        model.savePlan("count", 4, 5, null)
        val detail = model.habitDetail.value
        assertEquals(2, detail.plan?.version)
        assertNull(detail.progress)
        assertFalse(detail.busy)
        assertTrue(detail.message!!.contains("已保存"))
    }

    @Test fun planVersionConflictKeepsLoadedPlanForRetry() {
        val plans = FakePlans(initial.copy(method = "count", weeklyTargetDays = 3, targetCount = 5, unit = "页"))
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        plans.saveFailure = ApiFailure(409, "plan_version_conflict")

        model.savePlan("timed", 3, null, 1800)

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
        assertEquals("获取建议超时，请重试", model.habitForm.value.message)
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
        model.saveCreatedHabitPlan(3, 5)
        assertTrue(model.habitForm.value.saved)
        assertEquals(1, habits.createCalls)
    }

    @Test fun generationTimeoutLeavesInputsEditableAndUsesOriginalIdForTransportRetry() {
        val auth = FakeAuth()
        val model = model(auth, FakeHabits(), FakePlans(initial))
        model.updateHabitName("通勤阅读")
        model.previewHabit()
        auth.agentFailure = java.net.SocketTimeoutException()
        model.requestAgentSuggestion()
        assertEquals("获取建议超时，请重试", model.habitForm.value.message)
        assertEquals("通勤阅读", model.habitForm.value.name)
        assertFalse(model.habitForm.value.saving)
        model.requestAgentSuggestion()
        assertEquals(auth.agentRequestIds[0], auth.agentRequestIds[1])

        model.openHabit(habit)
        model.requestHabitAgentSuggestion("午休")
        assertEquals("获取建议超时，请重试", model.habitDetail.value.message)
        auth.agentFailure = ApiFailure(503, "model_timeout")
        model.requestHabitAgentSuggestion("午休")
        assertEquals(auth.agentRequestIds[2], auth.agentRequestIds[3])
        assertEquals("获取建议超时，请重试", model.habitDetail.value.message)
        assertFalse(model.habitDetail.value.busy)
        assertNull(model.habitDetail.value.agentDraft)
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
        assertNull(model.habitForm.value.message)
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
        assertNull(model.habitDetail.value.message)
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
        model.updateProfile("已占用", "")
        assertEquals("昵称已被使用", model.state.value.message)
        assertNull(model.state.value.showcase?.nickname)
        assertEquals(0, model.state.value.profileSaveVersion)
        auth.updateFailure = null
        model.updateProfile("新昵称", "")
        assertEquals("新昵称", model.state.value.showcase?.nickname)
        assertEquals("Asia/Shanghai", model.state.value.showcase?.timeZone)
        assertEquals(1, model.state.value.profileSaveVersion)
    }

    @Test fun savedProfileReadFailureDoesNotRepeatWriteOrReportSaveFailure() {
        for (failure in listOf(ApiFailure(503), IOException())) {
            val auth = FakeAuth()
            val model = model(auth, FakeHabits(), FakePlans(initial))
            model.refreshProfile()
            auth.profileFailure = failure
            model.updateProfile("新昵称", "guardian")
            assertEquals(1, model.state.value.profileSaveVersion)
            assertEquals("资料已保存，请刷新后核对", model.state.value.message)
            assertFalse(model.state.value.busy)
            assertNull(model.state.value.showcase?.nickname)
            auth.profileFailure = null
            model.refreshProfile()
            assertEquals("新昵称", model.state.value.showcase?.nickname)
            assertEquals(1, model.state.value.profileSaveVersion)
            assertEquals(1, auth.profileWrites)
        }
    }

    @Test fun waitingForProfileReadPreventsDuplicateSaveAndAdvancesOnlyOnce() {
        val auth = FakeAuth()
        val model = model(auth, FakeHabits(), FakePlans(initial))
        val gate = CompletableDeferred<Unit>()
        auth.pendingProfile = gate
        model.updateProfile("晨读", "")
        model.updateProfile("第二次", "")
        assertTrue(model.state.value.busy)
        assertEquals(0, model.state.value.profileSaveVersion)
        gate.complete(Unit)
        assertEquals(1, auth.profileWrites)
        assertEquals("晨读", model.state.value.showcase?.nickname)
        assertEquals(1, model.state.value.profileSaveVersion)
        assertFalse(model.state.value.busy)
    }

    @Test fun profileReadbackCannotReplaceAccountOrExposeAnotherUsersDetails() {
        val auth = FakeAuth()
        val model = model(auth, FakeHabits(), FakePlans(initial))
        model.refreshProfile()
        auth.showcase = ProfileShowcase("b@example.com", "其他人")
        model.updateProfile("晨读", "")
        assertEquals("a@example.com", model.state.value.email)
        assertEquals("a@example.com", model.state.value.showcase?.email)
        assertEquals("资料已保存，请刷新后核对", model.state.value.message)
        model.refreshProfile()
        assertEquals("a@example.com", model.state.value.email)
        assertEquals("a@example.com", model.state.value.showcase?.email)
    }

    @Test fun unauthorizedProfileReadbackEndsSessionWithoutSuccessSignal() {
        val auth = FakeAuth()
        val model = model(auth, FakeHabits(), FakePlans(initial))
        auth.profileFailure = ApiFailure(401)
        model.updateProfile("晨读", "")
        assertNull(model.state.value.email)
        assertEquals(0, model.state.value.profileSaveVersion)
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
            auth.generateAgentDraft("token", habit.id, UUID.randomUUID(), "reading", null, null)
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

    @Test fun failedReplacementNeverLeavesAnOldPreviewToAccept() {
        val auth = FakeAuth()
        val habits = FakeHabits()
        val model = model(auth, habits, FakePlans(initial))
        model.updateHabitName("通勤阅读")
        model.previewHabit()
        model.requestAgentSuggestion("晚上")
        assertNotNull(model.habitForm.value.agentSuggestion)
        auth.agentFailure = IOException()
        model.requestAgentSuggestion("早晨")
        assertNull(model.habitForm.value.agentSuggestion)
        assertTrue(model.habitForm.value.manualMode)
        model.decideAgentSuggestion(true)
        assertEquals(0, habits.createCalls)
        model.requestAgentSuggestion("早晨")
        model.requestAgentSuggestion("午休")
        val ids = auth.agentRequestIds
        assertNotEquals(ids[0], ids[1])
        assertEquals(ids[1], ids[2])
        assertNotEquals(ids[2], ids[3])
    }

    @Test fun decisionFailureRetainsTheOriginalChoiceAndRejectAllowsAnotherDraft() {
        val auth = FakeAuth()
        val model = model(auth, FakeHabits(), FakePlans(initial))
        model.openHabit(habit)
        model.requestHabitAgentSuggestion("晚上")
        auth.decisionFailure = IOException()
        model.decideHabitAgentSuggestion(false)
        model.decideHabitAgentSuggestion(true)
        assertNotNull(model.habitDetail.value.agentDraft)
        assertEquals(1, auth.decisions.size)
        auth.decisionFailure = null
        model.decideHabitAgentSuggestion(false)
        assertEquals(auth.decisions[0], auth.decisions[1])
        assertNull(model.habitDetail.value.agentDraft)
        model.requestHabitAgentSuggestion("午休")
        assertNotEquals(auth.agentRequestIds[0], auth.agentRequestIds[1])
        assertNotNull(model.habitDetail.value.agentDraft)
        auth.decisionFailure = ApiFailure(409, "plan_version_conflict")
        model.decideHabitAgentSuggestion(true)
        assertNull(model.habitDetail.value.agentDraft)
        assertEquals(initial, model.habitDetail.value.plan)
    }

    @Test fun retryAfterPlanSaveFailureKeepsOneHabit() {
        val habits = FakeHabits()
        val plans = FakePlans(initial)
        val model = model(FakeAuth(), habits, plans)
        model.updateHabitName("通勤阅读")
        model.previewHabit()
        model.requestAgentSuggestion()
        plans.saveFailure = ApiFailure(503)
        model.decideAgentSuggestion(true)
        assertEquals(habit, model.habitForm.value.createdHabit)
        assertNotNull(model.habitForm.value.agentSuggestion)
        assertFalse(model.habitForm.value.saved)
        plans.saveFailure = null
        model.decideAgentSuggestion(true)
        assertEquals(1, habits.createCalls)
        assertTrue(model.habitForm.value.saved)
    }

    @Test fun retryAfterSavedPlanResponseIsLostDoesNotAdvanceTheVersionAgain() {
        val habits = FakeHabits()
        val plans = FakePlans(initial)
        val model = model(FakeAuth(), habits, plans)
        model.updateHabitName("通勤阅读")
        model.previewHabit()
        model.requestAgentSuggestion()
        plans.loseSaveResponse = true
        model.decideAgentSuggestion(true)
        assertFalse(model.habitForm.value.saved)
        assertEquals(2, plans.plan.version)
        plans.loseSaveResponse = false
        model.decideAgentSuggestion(true)
        assertEquals(1, habits.createCalls)
        assertEquals(2, plans.plan.version)
        assertTrue(model.habitForm.value.saved)
    }

    @Test fun withdrawalClearsOnlyTheMatchingSuccessAndInvalidatesStaleLedger() {
        val plans = FakePlans(initial.copy(method = "count", weeklyTargetDays = 3, targetCount = 5, unit = "页"))
        val model = model(FakeAuth(), FakeHabits(), plans)
        model.openHabit(habit)
        model.submitCheckIn(5)
        val accepted = requireNotNull(model.habitDetail.value.successfulCheckIn)
        plans.history = listOf(accepted, accepted.copy(id = "older"))
        model.loadHistory()
        assertNotNull(model.habitDetail.value.ledger)
        plans.withdrawFailure = ApiFailure(409, "check_in_already_spent")
        model.withdrawCheckIn(accepted)
        assertTrue(model.habitDetail.value.message!!.contains("已用于副本"))
        assertEquals(accepted, model.habitDetail.value.successfulCheckIn)
        plans.withdrawFailure = null
        plans.ledgerFailure = ApiFailure(503)
        model.withdrawCheckIn(accepted)
        assertNull(model.habitDetail.value.successfulCheckIn)
        assertNull(model.habitDetail.value.ledger)
        assertFalse(habit.id in model.habitList.value.recentAwards)
        assertEquals("Withdrawn", model.habitDetail.value.history.first().status)
        assertEquals("Valid", model.habitDetail.value.history.last().status)
        model.submitCheckIn(5)
        assertEquals(2, plans.submitIds.size)
        assertNotEquals(plans.submitIds.first(), plans.submitIds.last())
    }

    @Test fun invalidResetDoesNotReportAnEmailOrPasswordFormatProblem() {
        val auth = FakeAuth()
        val model = HomeViewModel(auth, CoroutineScope(Dispatchers.Unconfined), FakeHabits(), planRepository = FakePlans(initial))
        model.resetPassword("expired", "testPassword123")
        assertTrue(model.state.value.message!!.contains("重置凭证"))
    }

    private fun model(auth: FakeAuth, habits: FakeHabits, plans: FakePlans) =
        HomeViewModel(auth, CoroutineScope(Dispatchers.Unconfined), habits, planRepository = plans).also {
            it.login("a@example.com", "password123")
        }

    private class FakeAuth : AuthRepository, AgentRepository {
        var showcase = ProfileShowcase("a@example.com")
        var profileFailure: Exception? = null
        var pendingProfile: CompletableDeferred<Unit>? = null
        var profileWrites = 0
        var updateFailure: ApiFailure? = null
        var agentFailure: Exception? = null
        var decisionFailure: Exception? = null
        val decisions = mutableListOf<Pair<UUID, Boolean>>()
        override suspend fun resetPassword(token: String, newPassword: String): Unit =
            throw ApiFailure(400, "invalid_password_reset")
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
            pendingProfile?.await()
            profileFailure?.let { throw it }
            return showcase
        }
        override suspend fun updateProfile(accessToken: String, nickname: String?, avatar: String?) {
            profileWrites++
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
            confirm: Boolean): String {
            decisions += requestId to confirm
            decisionFailure?.let { throw it }
            return if (confirm) "Confirmed" else "Rejected"
        }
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
        var pendingSave: CompletableDeferred<Unit>? = null
        var progressFailure: IOException? = null
        var saveFailure: ApiFailure? = null
        var loseSaveResponse = false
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
            pendingSave?.await()
            saveFailure?.let { throw it }
            this.plan = plan.copy(version = plan.version + 1)
            if (loseSaveResponse) throw IOException()
            return this.plan
        }
        override suspend fun weeklyProgress(token: String, habitId: String): WeeklyProgress {
            progressFailure?.let { throw it }
            return progress
        }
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
