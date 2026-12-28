package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.IOException
import kotlinx.coroutines.*
import org.json.JSONException
import org.junit.Assert.*
import org.junit.Test

class Issue198PreparationFeedbackTest {
    private val option = RaidOption("template", 1, "Habits守护者", true, emptyList(), 2,
        listOf("timed-contribution"), RaidDuration(1440, 10080, 1440), listOf("normal", "hard"))
    private fun preparation(a: Boolean? = true, b: Boolean? = null, version: Int = 1) =
        RaidPreparation("prep", version, "template", 1, "timed-contribution", 1440, "normal",
            listOf(a, b).count { it == true }, listOf(RaidPreparationMember("a", a), RaidPreparationMember("b", b)))
    private fun roster(role: String) = listOf(SquadMember("a", "Leader", "甲", null, role == "Leader"),
        SquadMember("b", "Member", "乙", null, role == "Member"))
    private fun state(config: RaidPreparation = preparation(), role: String = "Leader",
        blockers: List<String> = if (config.readyCount < 2) listOf("pending_confirmation", "insufficient_players") else emptyList()): RaidPreparationState {
        val ready = RaidReadiness(config, role == "Leader" && blockers.isEmpty(), blockers,
            role == "Leader", true, null, null, null)
        return RaidPreparationState(squadId = "team", open = true, options = listOf(option), roster = roster(role),
            saved = config, templateId = "template", participantIds = setOf("a", "b"), objective = "timed-contribution",
            durationMinutes = 1440, difficulty = "normal", readiness = ready)
    }

    @Test fun durationLabelsNeverRoundOrAlterMinuteBasedValidation() {
        assertEquals("1 天", raidDurationLabel(1440))
        assertEquals("7 天", raidDurationLabel(10080))
        assertEquals("25 小时", raidDurationLabel(1500))
        assertEquals("90 分钟", raidDurationLabel(90))
        assertEquals("0 分钟", raidDurationLabel(0))
        assertTrue(raidPreparationFeedback(state(), "Leader").summary.contains("1 天"))
        assertFalse(state().copy(durationMinutes = 1500).canSave("Leader"))
        assertTrue(state().copy(durationMinutes = 2880).canSave("Leader"))
    }

    @Test fun oneUnpreparedMemberIsNamedAndBothSidesKnowWhoActsNext() {
        val leader = raidPreparationFeedback(state(), "Leader")
        assertEquals(RaidFeedbackStage.Pending, leader.stage)
        assertEquals(listOf("已准备", "尚未准备"), leader.members.map { it.status })
        assertTrue(leader.missing.any { it.contains("等待 乙 确认") })
        assertTrue(leader.missing.any { it.contains("已准备 1 人，至少需要 2 人") })
        assertFalse(leader.start!!.enabled)
        assertTrue(leader.start.disabledReason!!.contains("乙"))
        assertTrue(leader.nextStep.contains("乙"))
        val member = raidPreparationFeedback(state(role = "Member"), "Member")
        assertNull(member.start)
        assertTrue(member.confirm!!.enabled)
        assertTrue(member.nextStep.contains("请你"))
        assertEquals("队员（我）", member.members[1].identity)
    }

    @Test fun allReadyEnablesOnlyLeaderStartAndMemberWaitsForNamedLeader() {
        val leader = raidPreparationFeedback(state(preparation(true, true)), "Leader")
        val member = raidPreparationFeedback(state(preparation(true, true), "Member"), "Member")
        assertEquals(RaidFeedbackStage.Ready, leader.stage)
        assertTrue(leader.start!!.enabled)
        assertTrue(leader.missing.isEmpty())
        assertTrue(leader.nextStep.contains("由你启动"))
        assertNull(member.start)
        assertTrue(member.nextStep.contains("等待队长 甲 启动"))
        assertNull(member.confirm)
        assertTrue(member.cancel!!.enabled)
    }

    @Test fun updatedConfigurationMarksBothMembersForReconfirmation() {
        val feedback = raidPreparationFeedback(state(preparation(null, null, 2), "Member")
            .copy(requiresReconfirmation = true), "Member")
        assertEquals(RaidFeedbackStage.ConfigurationChanged, feedback.stage)
        assertFalse(feedback.summary.contains("版本"))
        assertTrue(feedback.members.all { it.status.contains("待重新确认") })
        assertTrue(feedback.confirm!!.enabled)
        assertTrue(feedback.missing.any { it.contains("甲、乙") })
    }

    @Test fun unsavedDraftCannotConfirmOldVersionOrStart() {
        val draft = state(preparation(true, true)).copy(difficulty = "hard")
        val feedback = raidPreparationFeedback(draft, "Leader")
        assertEquals(RaidFeedbackStage.ConfigurationChanged, feedback.stage)
        assertFalse(feedback.start!!.enabled)
        assertFalse(feedback.cancel!!.enabled)
        assertTrue(feedback.nextStep.contains("保存配置"))
        assertTrue(draft.canSave("Leader"))
    }

    @Test fun everySubmissionHasSpecificTextAndDisablesActions() {
        val labels = mapOf(RaidPreparationOperation.Confirming to "正在确认参战",
            RaidPreparationOperation.Cancelling to "正在取消参战", RaidPreparationOperation.Saving to "正在保存配置",
            RaidPreparationOperation.Starting to "正在启动副本", RaidPreparationOperation.RecoveringStart to "正在查询当前场次")
        labels.forEach { (operation, title) ->
            val feedback = raidPreparationFeedback(state().copy(busy = true, operation = operation, readiness = null), "Leader")
            assertEquals(RaidFeedbackStage.Submitting, feedback.stage)
            assertEquals(title, feedback.heading)
            assertFalse(feedback.refresh.enabled)
            assertFalse(feedback.start!!.enabled)
            assertFalse(feedback.confirm!!.enabled)
            assertTrue(feedback.readyText.contains("待核实"))
        }
    }

    @Test fun unknownOutcomeOffersQueryInsteadOfAnotherStartOrFakedReadyCount() {
        val feedback = raidPreparationFeedback(state(preparation(true, true))
            .copy(startUncertain = true, readiness = null, message = "查询失败"), "Leader")
        assertEquals(RaidFeedbackStage.Unknown, feedback.stage)
        assertEquals("查询当前场次", feedback.refresh.label)
        assertTrue(feedback.refresh.enabled)
        assertFalse(feedback.start!!.enabled)
        assertTrue(feedback.start.disabledReason!!.contains("不能直接再次启动"))
        assertTrue(feedback.members.all { it.status == "状态待刷新核实" })
    }

    @Test fun startedStateSwitchesToEnterAndDoesNotExposeChoicesOrStart() {
        val base = state(preparation(true, true), "Member")
        val feedback = raidPreparationFeedback(base.copy(readiness = base.readiness!!.copy(
            runId = "same-run", canStart = false, canConfigure = false, canChoose = false,
            blockers = listOf("already_started"))), "Member")
        assertEquals(RaidFeedbackStage.Started, feedback.stage)
        assertTrue(feedback.enter!!.enabled)
        assertEquals("进入战斗", feedback.enter.label)
        assertNull(feedback.start)
        assertNull(feedback.confirm)
        assertNull(feedback.cancel)
        val entered = raidPreparationFeedback(base.copy(readiness = null, battleTarget = BattleTarget("team", "same-run")), "Member")
        assertTrue(entered.members.all { it.status == "已参战" })
        assertNull(entered.enter)
    }

    @Test fun startedOutsiderDoesNotGetInventedBattleEntry() {
        val base = state(preparation(true, true), "Member")
        val feedback = raidPreparationFeedback(base.copy(readiness = base.readiness!!.copy(canStart = false,
            canChoose = false, canConfigure = false, blockers = listOf("already_started"))), "Member")
        assertEquals(RaidFeedbackStage.Started, feedback.stage)
        assertNull(feedback.enter)
        assertTrue(feedback.missing.single().contains("本人不在当前参战名单"))
    }

    @Test fun cancelledAndExcludedMembersAreDifferentAndMissingReasonsAreSpecific() {
        val cancelled = raidPreparationFeedback(state(preparation(true, false), blockers = listOf("insufficient_players")), "Leader")
        assertEquals("已取消参战", cancelled.members[1].status)
        assertTrue(cancelled.missing.any { it.contains("乙 已取消") })
        val base = state(role = "Member")
        val config = base.saved!!.copy(members = listOf(RaidPreparationMember("a", true)))
        val excluded = raidPreparationFeedback(base.copy(saved = config,
            readiness = base.readiness!!.copy(preparation = config, canChoose = false)), "Member")
        assertEquals("未选入本轮", excluded.members[1].status)
        assertNull(excluded.confirm)
        assertTrue(excluded.missing.any { it.contains("本人未被选入") })
        val blocked = raidPreparationFeedback(state(preparation(true, true), blockers =
            listOf("insufficient_level", "raid_template_unavailable")), "Leader")
        assertTrue(blocked.missing.any { it.contains("等级不足") })
        assertTrue(blocked.missing.any { it.contains("配置已失效") })
    }

    @Test fun zeroActionPointsDoNotInventAStartRestriction() {
        val base = state(preparation(true, true))
        val feedback = raidPreparationFeedback(base.copy(readiness = base.readiness!!.copy(
            canAfford = RaidAffordability(false, false, false, false))), "Leader")
        assertTrue(feedback.start!!.enabled)
        assertTrue(feedback.missing.isEmpty())
    }

    @Test fun saveDisabledReasonsExplainCountDurationPermissionsAndNoChanges() {
        val base = state()
        assertTrue(raidSaveDisabledReason(base.copy(participantIds = setOf("a")), "Leader")!!.contains("当前已选 1 人"))
        assertTrue(raidSaveDisabledReason(base.copy(durationMinutes = 1500), "Leader")!!.contains("每次增加 1440"))
        assertTrue(raidSaveDisabledReason(base.copy(startUncertain = true), "Leader")!!.contains("查询当前场次"))
        assertEquals("仅队长可以保存配置", raidSaveDisabledReason(base, "Member"))
        assertTrue(raidSaveDisabledReason(base, "Leader")!!.contains("无需再次保存"))
        assertNull(raidSaveDisabledReason(base.copy(difficulty = "hard"), "Leader"))
    }

    @Test fun noConfigurationTellsLeaderToSaveAndMemberToWait() {
        val base = state().copy(saved = null, readiness = null)
        assertEquals(RaidFeedbackStage.NoConfiguration, raidPreparationFeedback(base, "Leader").stage)
        assertTrue(raidPreparationFeedback(base, "Member").nextStep.contains("等待队长 甲 保存"))
        assertNull(raidPreparationFeedback(base, "Leader").start)
    }

    @Test fun failedInitialReadDoesNotPretendThereIsNoConfiguration() {
        val failed = state().copy(saved = null, readiness = null, message = "网络异常")
        val feedback = raidPreparationFeedback(failed, "Leader")
        assertEquals(RaidFeedbackStage.Unknown, feedback.stage)
        assertTrue(feedback.nextStep.contains("重新读取"))
        assertTrue(feedback.refresh.enabled)
        assertTrue(feedback.missing.single().contains("尚未取得可信"))
    }

    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Auth : AuthRepository {
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String) = AuthSession(email, email)
        override suspend fun currentAccount(accessToken: String) = accessToken
        override suspend fun logout(accessToken: String) = Unit
    }
    private inner class Backend : SquadRepository, RaidPreparationRepository {
        var saved = preparation(null, null)
        var runId: String? = null
        var choices = 0
        var starts = 0
        var saves = 0
        var choiceGate: CompletableDeferred<Unit>? = null
        var startGate: CompletableDeferred<Unit>? = null
        var saveGate: CompletableDeferred<Unit>? = null
        var failChoice = false
        var dropStart = false
        var failStartReadback = false
        var malformedSavedRead = false
        override suspend fun squads(token: String, page: Int) = SquadPage()
        override suspend fun squad(token: String, id: String) = SquadInfo(id, "双人队", "", 5, 2, 1,
            token == "leader", token == "leader", if (token == "leader") "Leader" else "Member")
        override suspend fun members(token: String, id: String, page: Int) = SquadMembersPage(roster(if (token == "leader") "Leader" else "Member"))
        override suspend fun currentInvitation(token: String, id: String): SquadInvitation = throw ApiFailure(404)
        override suspend fun updateSquad(token: String, changes: SquadInfo) = Unit
        override suspend fun disbandSquad(token: String, id: String, expectedVersion: Int) = Unit
        override suspend fun raidOptions(token: String, squadId: String) = listOf(option)
        override suspend fun raidPreparation(token: String, squadId: String): RaidPreparation? {
            if (malformedSavedRead && saves > 0) throw JSONException("fixture")
            return if (runId == null) saved else null
        }
        override suspend fun raidReadiness(token: String, squadId: String): RaidReadiness {
            if (starts > 0 && failStartReadback) throw IOException()
            val blockers = if (runId != null) listOf("already_started") else buildList {
                if (saved.members.any { it.participating == null }) add("pending_confirmation")
                if (saved.readyCount < 2) add("insufficient_players")
            }
            return RaidReadiness(saved, token == "leader" && blockers.isEmpty(), blockers,
                token == "leader" && runId == null, runId == null, runId, null, null)
        }
        override suspend fun chooseRaidParticipation(token: String, squadId: String, preparationId: String, version: Int, participating: Boolean) {
            choices++
            choiceGate?.await()
            if (failChoice) throw IOException()
            if (version != saved.version) throw ApiFailure(409, "raid_reconfirmation_required")
            val id = if (token == "leader") "a" else "b"
            val members = saved.members.map { if (it.membershipId == id) it.copy(participating = participating) else it }
            saved = saved.copy(members = members, readyCount = members.count { it.participating == true })
        }
        override suspend fun saveRaidPreparation(token: String, squadId: String, input: RaidPreparationInput): RaidPreparation {
            saves++
            saveGate?.await()
            saved = saved.copy(version = saved.version + 1, difficulty = input.difficulty, readyCount = 0,
                members = input.participantMembershipIds.map { RaidPreparationMember(it, null) })
            return saved
        }
        override suspend fun startRaid(token: String, squadId: String, preparationId: String, version: Int): RaidStartReceipt {
            starts++
            startGate?.await()
            runId = "same-run"
            if (dropStart) throw IOException()
            return RaidStartReceipt(runId!!, preparationId, version)
        }
    }
    private fun model(backend: Backend, role: String = "leader") = HomeViewModel(Auth(), scope,
        squadRepository = backend, raidRepository = backend).also {
        it.login(role, "password123"); it.openSquadRaid("team"); it.refreshRaidReadiness()
    }
    private fun feedback(model: HomeViewModel) = raidPreparationFeedback(model.squadPanel.value.raid,
        model.squadPanel.value.selected?.myRole)

    @Test fun twoClientsProgressFromPendingToReadyStartingAndSameRun() {
        val backend = Backend()
        val a = model(backend)
        val b = model(backend, "member")
        a.chooseRaidParticipation(true)
        b.refreshRaidReadiness()
        assertEquals(listOf("已准备", "尚未准备"), feedback(b).members.map { it.status })
        b.chooseRaidParticipation(true)
        a.refreshRaidReadiness()
        assertTrue(feedback(a).start!!.enabled)
        assertTrue(feedback(b).nextStep.contains("等待队长"))
        backend.startGate = CompletableDeferred()
        a.startRaid(); a.startRaid()
        assertEquals("正在启动副本", feedback(a).heading)
        assertFalse(feedback(a).start!!.enabled)
        assertEquals(1, backend.starts)
        backend.startGate!!.complete(Unit)
        b.refreshRaidReadiness()
        assertEquals(BattleTarget("team", "same-run"), a.squadPanel.value.raid.battleTarget)
        assertEquals(a.squadPanel.value.raid.battleTarget, b.squadPanel.value.raid.battleTarget)
        assertEquals(RaidFeedbackStage.Started, feedback(b).stage)
    }

    @Test fun saveInvalidatesBothClientsAndRequiresReconfirmation() {
        val backend = Backend().apply { saved = preparation(true, true) }
        val a = model(backend)
        val b = model(backend, "member")
        a.setRaidDifficulty("hard")
        assertFalse(feedback(a).start!!.enabled)
        backend.saveGate = CompletableDeferred()
        a.saveRaidPreparation()
        assertEquals("正在保存配置", feedback(a).heading)
        backend.saveGate!!.complete(Unit)
        a.refreshRaidReadiness(); b.onForeground()
        assertEquals(RaidFeedbackStage.ConfigurationChanged, feedback(a).stage)
        assertTrue(feedback(b).members.all { it.status.contains("待重新确认") })
        assertTrue(feedback(b).summary.contains("困难"))
        a.startRaid()
        assertEquals(0, backend.starts)
        b.setRaidDifficulty("normal")
        assertEquals("hard", b.squadPanel.value.raid.difficulty)
        b.chooseRaidParticipation(true); a.chooseRaidParticipation(true); a.refreshRaidReadiness()
        assertEquals(RaidFeedbackStage.Ready, feedback(a).stage)
        assertTrue(feedback(a).start!!.enabled)
    }

    @Test fun confirmationFailureResetsBusyAndQueriesBeforeExplicitRetry() {
        val backend = Backend()
        val b = model(backend, "member")
        backend.choiceGate = CompletableDeferred()
        backend.failChoice = true
        b.chooseRaidParticipation(true); b.chooseRaidParticipation(true)
        assertEquals("正在确认参战", feedback(b).heading)
        assertEquals("正在确认，请稍候", feedback(b).members[1].status)
        assertEquals(1, backend.choices)
        backend.choiceGate!!.complete(Unit)
        assertEquals(RaidFeedbackStage.Unknown, feedback(b).stage)
        assertTrue(feedback(b).refresh.enabled)
        assertNull(b.squadPanel.value.raid.operation)
        backend.failChoice = false
        b.refreshRaidReadiness()
        assertEquals(1, backend.choices)
        b.chooseRaidParticipation(true)
        assertEquals("已准备", feedback(b).members[1].status)
    }

    @Test fun cancellationShowsPendingThenCancelledAndLeaderSeesMissingPerson() {
        val backend = Backend().apply { saved = preparation(true, true) }
        val a = model(backend)
        val b = model(backend, "member")
        backend.choiceGate = CompletableDeferred()
        b.chooseRaidParticipation(false)
        assertEquals("正在取消参战", feedback(b).heading)
        assertEquals("正在取消，请稍候", feedback(b).members[1].status)
        backend.choiceGate!!.complete(Unit)
        a.refreshRaidReadiness()
        assertEquals("已取消参战", feedback(a).members[1].status)
        assertTrue(feedback(a).missing.any { it.contains("乙 已取消") })
        assertTrue(feedback(b).confirm!!.enabled)
        assertNull(feedback(b).cancel)
    }

    @Test fun lostStartAndFailedQueryOfferOnlyRecoveryUntilSameRunIsFound() {
        val backend = Backend().apply { saved = preparation(true, true); dropStart = true; failStartReadback = true }
        val a = model(backend)
        a.startRaid()
        assertEquals(RaidFeedbackStage.Unknown, feedback(a).stage)
        assertEquals("查询当前场次", feedback(a).refresh.label)
        a.startRaid()
        assertEquals(1, backend.starts)
        backend.failStartReadback = false
        a.refreshRaidReadiness()
        assertEquals(RaidFeedbackStage.Started, feedback(a).stage)
        assertEquals(1, backend.starts)
    }

    @Test fun malformedSaveReplyDoesNotLeaveSubmissionStuckAndRefreshRecoversNewVersion() {
        val backend = Backend().apply { saved = preparation(true, true); malformedSavedRead = true }
        val a = model(backend)
        a.setRaidDifficulty("hard"); a.saveRaidPreparation()
        assertFalse(a.squadPanel.value.raid.busy)
        assertNull(a.squadPanel.value.raid.operation)
        assertTrue(a.squadPanel.value.raid.message.orEmpty().contains("回执无效"))
        a.refreshRaidReadiness()
        assertEquals(2, a.squadPanel.value.raid.saved?.version)
        assertEquals(RaidFeedbackStage.ConfigurationChanged, feedback(a).stage)
    }
}
