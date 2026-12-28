package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.IOException
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class Issue164176196Test {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Auth : AuthRepository {
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String) = AuthSession(email, email)
        override suspend fun currentAccount(accessToken: String) = accessToken
        override suspend fun logout(accessToken: String) = Unit
    }

    @Test fun normalGrowthCardShowsProgressAndRemaining() {
        val result = growthCardContent(ProfileShowcase("test", level = 2, experience = 140, experienceInLevel = 40,
            experienceRequiredForLevelUp = 150, experienceRemainingForLevelUp = 110))
        assertEquals("等级 2", result.level)
        assertEquals("本级经验 40 / 150", result.progress)
        assertEquals("距离升级还差 110 经验", result.remaining)
        assertEquals(40f / 150f, result.fraction!!, 0.0001f)
    }

    @Test fun justUpgradedCardStartsAtZeroAndKeepsNewLevel() {
        val result = growthCardContent(ProfileShowcase("test", level = 2, experience = 10,
            experienceInLevel = 0, experienceRequiredForLevelUp = 15, experienceRemainingForLevelUp = 15))
        assertEquals("等级 2", result.level)
        assertEquals("本级经验 0 / 15", result.progress)
        assertEquals("距离升级还差 15 经验", result.remaining)
        assertEquals(0f, result.fraction)
    }

    @Test fun maxLevelNeverRendersDenominatorOrProgressBar() {
        val result = growthCardContent(ProfileShowcase("test", level = 7, isMaxLevel = true,
            experience = Long.MAX_VALUE, experienceInLevel = Long.MAX_VALUE,
            experienceRequiredForLevelUp = null, experienceRemainingForLevelUp = null))
        assertTrue(result.level.contains("已满级"))
        assertNull(result.progress)
        assertNull(result.fraction)
        assertEquals("已达到当前最高等级", result.remaining)
    }

    @Test fun malformedGrowthValuesDoNotRenderNegativeOrEmptyDenominators() {
        val profile = ProfileShowcase("test", experienceInLevel = -2, experienceRequiredForLevelUp = 0,
            experienceRemainingForLevelUp = -9)
        assertNull(growthCardContent(profile).progress)
        assertNull(growthCardContent(profile).fraction)
        assertEquals("距离升级还差 0 经验", growthCardContent(profile).remaining)
        assertEquals(1f, growthCardContent(profile.copy(experienceInLevel = Long.MAX_VALUE,
            experienceRequiredForLevelUp = 10)).fraction)
    }

    private val income = ActionPointEntry("credit", "check-in", "Credit", 3, "CheckInCompleted", "2026-12-18T12:00:00Z", 1)
    private val reversal = income.copy(id = "reversal", direction = "Debit", reason = "CheckInWithdrawn")
    private val expense = income.copy(id = "expense", checkInId = null, direction = "Debit", reason = "RaidAction",
        raidRunId = "run", raidActionId = "action")

    @Test fun ledgerRowsUseWordsAndSignsAndOnlyCheckInsOpenRecords() {
        val credit = ledgerRowContent(income.toListItem())
        val debit = ledgerRowContent(reversal.toListItem())
        val raid = ledgerRowContent(expense.toListItem())
        assertEquals("收入 +3 点", credit.change)
        assertEquals("支出 −3 点", debit.change)
        assertEquals("打卡收入", credit.title)
        assertEquals("打卡撤回冲销", debit.title)
        assertTrue(credit.canOpenRecord && debit.canOpenRecord)
        assertFalse(raid.canOpenRecord)
        assertEquals("用途：副本行动\n场次 run", raid.source)
        assertFalse(ledgerRowContent(expense.toListItem().copy(source = ActionPointSource(checkInId = "forged"))).canOpenRecord)
    }

    private inner class Plans : HabitPlanRepository by ServerRepository() {
        var fail = false
        var reads = 0
        var pending: CompletableDeferred<CheckInRecord>? = null
        override suspend fun actionPointLedger(token: String, page: Int, pageSize: Int) =
            ActionPointLedgerPage(listOf(income, reversal, expense))
        override suspend fun checkInDetail(token: String, id: String): CheckInRecord {
            reads++
            if (fail) throw IOException()
            return pending?.await() ?: CheckInRecord(id, "habit", "Withdrawn", 10, 3, 0,
                checkInDate = "2026-12-18", plan = CheckInPlanSnapshot(2, "count", 3, 10, null, "pages"))
        }
    }

    @Test fun originalRecordFailureRetryAndBackPreserveLedger() {
        val plans = Plans()
        val model = HomeViewModel(Auth(), scope, planRepository = plans)
        model.login("leader", "password123")
        model.loadActionPointLedger()
        plans.fail = true
        model.openLedgerRecord("credit")
        assertNotNull(model.ledgerRecord.value.message)
        plans.fail = false
        model.retryLedgerRecord()
        assertEquals("check-in", model.ledgerRecord.value.record?.id)
        assertEquals(2, model.ledgerRecord.value.record?.plan?.version)
        assertEquals("Withdrawn", model.ledgerRecord.value.record?.status)
        model.closeLedgerRecord()
        assertEquals(LedgerRecordState(), model.ledgerRecord.value)
        assertEquals(3, model.actionPointLedger.value.items.size)
        model.openLedgerRecord("expense")
        assertNull(model.ledgerRecord.value.entryId)
        assertEquals(2, plans.reads)
    }

    @Test fun lateRecordCannotReopenClosedDetailOrLeakAcrossAccounts() {
        val plans = Plans()
        val model = HomeViewModel(Auth(), scope, planRepository = plans)
        model.login("leader", "password123"); model.loadActionPointLedger()
        val pending = CompletableDeferred<CheckInRecord>()
        plans.pending = pending
        model.openLedgerRecord("credit")
        model.closeLedgerRecord()
        pending.complete(CheckInRecord("old", "habit", "Valid", 1, 1, 1))
        assertEquals(LedgerRecordState(), model.ledgerRecord.value)
        plans.pending = CompletableDeferred()
        model.openLedgerRecord("credit")
        model.signOut(); model.login("member", "password123")
        plans.pending!!.complete(CheckInRecord("old", "habit", "Valid", 1, 1, 1))
        assertEquals(LedgerRecordState(), model.ledgerRecord.value)
    }

    private class Squads : SquadRepository {
        override suspend fun squads(token: String, page: Int) = SquadPage()
        override suspend fun squad(token: String, id: String) = SquadInfo(id, "team", "", 5, 2, 1,
            token == "leader", token == "leader", if (token == "leader") "Leader" else "Member")
        override suspend fun members(token: String, id: String, page: Int) = SquadMembersPage(
            listOf(SquadMember("m1", "Leader", "甲", null, token == "leader"),
                SquadMember("m2", "Member", "乙", null, token == "member")))
        override suspend fun currentInvitation(token: String, id: String): SquadInvitation = throw ApiFailure(404)
        override suspend fun updateSquad(token: String, changes: SquadInfo) = Unit
        override suspend fun disbandSquad(token: String, id: String, expectedVersion: Int) = Unit
    }

    private class Raids : RaidPreparationRepository {
        var saved = RaidPreparation("prep", 1, "template", 1, "timed-contribution", 1440, "normal", 2,
            listOf(RaidPreparationMember("m1", true), RaidPreparationMember("m2", true)))
        var runId: String? = null
        var writes = 0
        var dropReceipt = false
        var failPost = false
        var failRecovery = false
        var corruptReceipt = false
        var postError: ApiFailure? = null
        var pending: CompletableDeferred<Unit>? = null
        var pendingRead: CompletableDeferred<RaidReadiness>? = null
        var lastIdentity: Pair<String, Int>? = null
        override suspend fun raidOptions(token: String, squadId: String) = listOf(RaidOption("template", 1, "Habits守护者",
            true, emptyList(), 2, listOf("timed-contribution"), RaidDuration(1440, 10080, 1440), listOf("normal", "hard")))
        override suspend fun raidPreparation(token: String, squadId: String) = if (runId == null) saved else null
        override suspend fun saveRaidPreparation(token: String, squadId: String, input: RaidPreparationInput) = saved
        override suspend fun raidReadiness(token: String, squadId: String): RaidReadiness {
            if (writes > 0 && failRecovery) throw IOException()
            return pendingRead?.await() ?: ready(token)
        }
        fun ready(token: String = "leader") = RaidReadiness(saved, token == "leader" && runId == null && saved.readyCount == 2,
            emptyList(), token == "leader" && runId == null, runId == null, runId, null, null)
        override suspend fun startRaid(token: String, squadId: String, preparationId: String, version: Int): RaidStartReceipt {
            writes++
            lastIdentity = preparationId to version
            pending?.await()
            postError?.let { throw it }
            if (failPost) throw IOException()
            runId = runId ?: "run-1"
            if (dropReceipt) throw IOException()
            return RaidStartReceipt(runId!!, if (corruptReceipt) "different-prep" else preparationId, version)
        }
    }

    private fun model(raids: Raids, token: String = "leader") = HomeViewModel(Auth(), scope,
        squadRepository = Squads(), raidRepository = raids).also {
        it.login(token, "password123"); it.openSquadRaid("team"); it.refreshRaidReadiness()
    }

    @Test fun leaderStartNavigatesAndDuplicateClicksDoNotPostAgain() {
        val raids = Raids()
        val model = model(raids)
        val pending = CompletableDeferred<Unit>()
        raids.pending = pending
        model.startRaid(); model.startRaid()
        assertTrue(model.squadPanel.value.raid.starting)
        assertNull(model.squadPanel.value.raid.battleTarget)
        assertEquals(1, raids.writes)
        pending.complete(Unit)
        assertEquals(BattleTarget("team", "run-1"), model.squadPanel.value.raid.battleTarget)
        assertEquals("prep" to 1, raids.lastIdentity)
        model.startRaid()
        assertEquals(1, raids.writes)
    }

    @Test fun lostReceiptRecoversSameRunWithoutSecondPost() {
        val raids = Raids().apply { dropReceipt = true }
        val model = model(raids)
        model.startRaid()
        assertEquals(1, raids.writes)
        assertEquals(BattleTarget("team", "run-1"), model.squadPanel.value.raid.battleTarget)
        assertFalse(model.squadPanel.value.raid.startUncertain)
    }

    @Test fun unknownResultBlocksPostUntilReadbackRecovers() {
        val raids = Raids().apply { dropReceipt = true; failRecovery = true }
        val model = model(raids)
        model.startRaid()
        assertTrue(model.squadPanel.value.raid.startUncertain)
        assertFalse(model.squadPanel.value.raid.busy)
        assertNull(model.squadPanel.value.raid.battleTarget)
        model.startRaid()
        assertEquals(1, raids.writes)
        raids.failRecovery = false
        model.refreshRaidReadiness()
        assertEquals(BattleTarget("team", "run-1"), model.squadPanel.value.raid.battleTarget)
        assertEquals(1, raids.writes)
    }

    @Test fun failedPostWithoutCreatedRunAllowsExplicitRetryAfterReadback() {
        val raids = Raids().apply { failPost = true }
        val model = model(raids)
        model.startRaid()
        assertNull(model.squadPanel.value.raid.battleTarget)
        assertFalse(model.squadPanel.value.raid.startUncertain)
        assertTrue(model.squadPanel.value.raid.message.orEmpty().contains("未查到场次"))
        raids.failPost = false
        model.startRaid()
        assertEquals(2, raids.writes)
        assertEquals("run-1", model.squadPanel.value.raid.battleTarget?.runId)
    }

    @Test fun memberReentryAndExistingRunPreflightNeverCreateAnotherRun() {
        val raids = Raids()
        val leader = model(raids)
        // The run appears between the displayed readiness and the start preflight.
        raids.runId = "existing-run"
        leader.startRaid()
        assertEquals(0, raids.writes)
        assertEquals("existing-run", leader.squadPanel.value.raid.battleTarget?.runId)
        val member = model(raids, "member")
        member.startRaid()
        assertEquals(leader.squadPanel.value.raid.battleTarget, member.squadPanel.value.raid.battleTarget)
        assertEquals(0, raids.writes)
        member.closeBattleEntry()
        member.refreshRaidReadiness()
        assertNull(member.squadPanel.value.raid.battleTarget)
        member.enterCurrentRaid()
        assertEquals("existing-run", member.squadPanel.value.raid.battleTarget?.runId)
    }

    @Test fun changedConfigurationAndUnconfirmedMembersBlockStart() {
        val raids = Raids()
        val model = model(raids)
        raids.saved = raids.saved.copy(version = 2, readyCount = 0)
        model.startRaid()
        assertEquals(0, raids.writes)
        assertEquals(2, model.squadPanel.value.raid.saved?.version)
        assertTrue(model.squadPanel.value.raid.message.orEmpty().contains("配置已更新"))
        model.startRaid()
        assertEquals(0, raids.writes)
    }

    @Test fun unsavedDraftCannotStartConfirmedServerConfiguration() {
        val raids = Raids()
        val model = model(raids)
        model.setRaidDifficulty("hard")
        model.startRaid()
        assertEquals(0, raids.writes)
    }

    @Test fun malformedReceiptRecoversCanonicalRunAnd403DoesNotNavigate() {
        val corrupt = Raids().apply { corruptReceipt = true }
        val first = model(corrupt)
        first.startRaid()
        assertEquals(BattleTarget("team", "run-1"), first.squadPanel.value.raid.battleTarget)
        val rejected = Raids().apply { postError = ApiFailure(403, "leader_required") }
        val second = model(rejected)
        second.startRaid()
        assertNull(second.squadPanel.value.raid.battleTarget)
        assertTrue(second.squadPanel.value.raid.message.orEmpty().contains("仅队长"))
        assertFalse(second.squadPanel.value.raid.message.orEmpty().contains("leader_required"))
    }

    @Test fun lateStartReceiptDoesNotNavigateAfterLogoutOrSwitchingSquads() {
        val raids = Raids()
        val model = model(raids)
        val pending = CompletableDeferred<Unit>()
        raids.pending = pending
        model.startRaid()
        model.signOut(); model.login("member", "password123")
        pending.complete(Unit)
        assertEquals(SquadPanelState(), model.squadPanel.value)
        val again = Raids()
        val second = model(again)
        again.pending = CompletableDeferred()
        second.startRaid(); second.closeSquads()
        again.pending!!.complete(Unit)
        assertEquals(SquadPanelState(), second.squadPanel.value)
    }

    @Test fun startReceiptParserIgnoresOpeningStatsForNavigation() {
        assertEquals(RaidStartReceipt("run", "prep", 1), parseRaidStartReceipt(
            """{"runId":"run","preparationId":"prep","version":1,"bossHp":16,"participants":[]}"""))
    }
}
