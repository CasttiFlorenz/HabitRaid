package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.IOException
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class Issue199200Test {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Auth : AuthRepository {
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String) = AuthSession(email, email)
        override suspend fun currentAccount(accessToken: String) = accessToken
        override suspend fun logout(accessToken: String) = Unit
    }
    private class Sessions : SessionStore {
        var value: StoredSession? = null
        override fun read() = value
        override fun write(value: StoredSession) { this.value = value }
        override fun clear(): Boolean { value = null; return true }
    }
    private class Selection : RaidSelectionStore {
        var owner: String? = null
        var id: String? = null
        override fun read(email: String) = id.takeIf { email == owner }
        override fun write(email: String, squadId: String) { owner = email; id = squadId }
        override fun clear() { owner = null; id = null }
    }
    private fun lobby(phase: String, run: String? = if (phase in setOf("active", "settling", "completed")) "run-$phase" else null,
        leader: Boolean = true) = RaidLobby(phase, if (phase == "preparing") "prep" else null,
        if (phase == "preparing") 1 else null, run, leader && phase in setOf("none", "completed"),
        leader && phase == "preparing", phase == "preparing", leader && phase == "preparing", leader && phase == "preparing")

    private inner class Backend : SquadRepository, RaidPreparationRepository, RaidContinuityRepository,
        HabitRepository, HabitPlanRepository by ServerRepository() {
        val phases = mutableMapOf("s1" to "preparing", "s2" to "active")
        val queries = mutableListOf<String>()
        val pending = mutableMapOf<String, CompletableDeferred<RaidLobby>>()
        var failure = false
        var unauthorized = false
        var cancelCalls = 0
        var choices = 0
        var cancelGate: CompletableDeferred<Unit>? = null
        var dropCancel = false
        var failAfterCancel = false
        var wrongOverview = false
        var latestVersion = 1
        var lastSaved: RaidPreparationInput? = null
        fun prep(id: String) = RaidPreparation("prep-$id", latestVersion, "template", 1, "timed-contribution", 1440, "normal", 2,
            listOf(RaidPreparationMember("$id-a", true), RaidPreparationMember("$id-b", true)))
        override suspend fun squads(token: String, page: Int) = SquadPage(if (page == 1) listOf(team("s1", token), team("s2", token)) else emptyList())
        fun team(id: String, token: String) = SquadInfo(id, "队伍$id", "", 5, 2, 1,
            token == "leader", token == "leader", if (token == "leader") "Leader" else "Member")
        override suspend fun squad(token: String, id: String) = team(id, token)
        override suspend fun members(token: String, id: String, page: Int) = SquadMembersPage(listOf(
            SquadMember("$id-a", "Leader", "甲", null, token == "leader"),
            SquadMember("$id-b", "Member", "乙", null, token != "leader")))
        override suspend fun currentInvitation(token: String, id: String): SquadInvitation = throw ApiFailure(404)
        override suspend fun updateSquad(token: String, changes: SquadInfo) = Unit
        override suspend fun disbandSquad(token: String, id: String, expectedVersion: Int) = Unit
        override suspend fun raidLobby(token: String, squadId: String): RaidLobby {
            queries += squadId
            if (unauthorized) throw ApiFailure(401)
            if (failure || failAfterCancel && cancelCalls > 0) throw IOException()
            return pending[squadId]?.await() ?: lobby(phases.getValue(squadId),
                run = if (phases[squadId] in setOf("active", "settling", "completed")) "run-$squadId" else null,
                leader = token == "leader").let { if (it.phase == "preparing") it.copy(preparationId = "prep-$squadId", version = latestVersion) else it }
        }
        override suspend fun cancelRaidPreparation(token: String, squadId: String, preparationId: String, version: Int) {
            cancelCalls++
            cancelGate?.await()
            if (phases[squadId] != "preparing") throw ApiFailure(409, "raid_roster_locked")
            if (version != latestVersion) throw ApiFailure(409, "raid_preparation_stale")
            phases[squadId] = "none"
            if (dropCancel) throw IOException()
        }
        override suspend fun raidRunOverview(token: String, squadId: String, runId: String) = RaidRunOverview(
            if (wrongOverview) "wrong-run" else runId, phases.getValue(squadId), "2026-12-20T08:00:00Z", null, "Habits守护者", 12, 16)
        override suspend fun raidOptions(token: String, squadId: String) = listOf(RaidOption("template", 1, "Habits守护者",
            true, emptyList(), 2, listOf("timed-contribution"), RaidDuration(1440, 10080, 1440), listOf("normal", "hard")))
        override suspend fun raidPreparation(token: String, squadId: String) = if (phases[squadId] == "preparing") prep(squadId) else null
        override suspend fun raidReadiness(token: String, squadId: String): RaidReadiness {
            if (phases[squadId] == "none") throw ApiFailure(404, "raid_preparation_not_found")
            return RaidReadiness(prep(squadId), token == "leader", emptyList(), token == "leader", true,
                null, null, null)
        }
        override suspend fun chooseRaidParticipation(token: String, squadId: String, preparationId: String, version: Int, participating: Boolean) { choices++ }
        override suspend fun saveRaidPreparation(token: String, squadId: String, input: RaidPreparationInput): RaidPreparation {
            lastSaved = input; phases[squadId] = "preparing"; return prep(squadId)
        }
        override suspend fun createHabit(accessToken: String, name: String, requestId: java.util.UUID) = Unit
        override suspend fun listHabits(accessToken: String) = emptyList<HabitSummary>()
        override suspend fun actionPointBalance(token: String) = 0L
    }
    private fun model(backend: Backend, sessions: Sessions = Sessions(), selection: Selection = Selection(),
        login: String? = "leader") = HomeViewModel(Auth(), scope, habits = backend, sessionStore = sessions,
        squadRepository = backend, planRepository = backend, raidRepository = backend,
        continuityRepository = backend, raidSelectionStore = selection).also { login?.let { user -> it.login(user, "password123") } }

    @Test fun allFiveLobbyPhasesHaveCorrectActionsAndDoNotInventPermissions() {
        assertEquals("创建备战", raidLobbyContent(lobby("none")).action)
        val preparing = raidLobbyContent(lobby("preparing"))
        assertTrue(preparing.openPreparation)
        assertNull(preparing.action)
        assertTrue(preparing.explanation.isEmpty())
        assertTrue(raidLobbyContent(lobby("preparing", leader = false)).openPreparation)
        for (missing in listOf(null, "", " ")) {
            val excluded = raidLobbyContent(lobby("preparing").copy(preparationId = missing))
            assertFalse(excluded.openPreparation)
            assertNull(excluded.action)
            assertTrue(excluded.explanation.contains("未被选入"))
        }
        val active = raidLobbyContent(lobby("active"))
        assertNull(active.action)
        assertTrue(active.explanation.isEmpty())
        assertTrue(raidLobbyContent(lobby("active", null)).explanation.contains("不在当前参战名单"))
        assertNull(raidLobbyContent(lobby("settling")).action)
        assertEquals(raidLobbyContent(lobby("none")), raidLobbyContent(lobby("completed")))
        assertTrue(raidLobbyContent(lobby("completed")).canCreate)
        assertFalse(raidLobbyContent(lobby("settling").copy(canCreate = true)).canCreate)
        assertNull(raidLobbyContent(lobby("active", null)).action)
        assertNull(raidLobbyContent(null).action)
        assertFalse(raidLobbyContent(lobby("future").copy(canCreate = true)).canCreate)
    }

    @Test fun allSquadCardsLoadAndLateOldSelectionIsIgnored() {
        val backend = Backend()
        val model = model(backend)
        model.refreshRaidHome()
        assertEquals(2, backend.queries.size)
        assertEquals(setOf("s1", "s2"), backend.queries.toSet())
        assertEquals(mapOf("s1" to "preparing", "s2" to "active"), model.raidHome.value.lobbies.mapValues { it.value.phase })
        backend.pending["s1"] = CompletableDeferred()
        model.selectRaidSquad("s1")
        model.selectRaidSquad("s2")
        assertEquals("active", model.raidHome.value.lobby?.phase)
        backend.pending.getValue("s1").complete(lobby("none"))
        assertEquals("s2", model.raidHome.value.selectedSquadId)
        assertEquals("run-s2", model.raidHome.value.lobby?.runId)
    }

    @Test fun coldProcessRestoreQueriesRealPhaseAndFindsSameRun() {
        val backend = Backend()
        val sessions = Sessions()
        val selection = Selection()
        val before = model(backend, sessions, selection)
        before.refreshRaidHome(); before.selectRaidSquad("s2")
        before.openRaidFromLobby("s2")
        val destination = before.squadPanel.value.raid.battleTarget
        val restored = model(backend, sessions, selection, login = null)
        restored.restoreSession(); restored.refreshRaidHome()
        assertEquals("s2", restored.raidHome.value.selectedSquadId)
        restored.openRaidFromLobby("s2")
        assertEquals(destination, restored.squadPanel.value.raid.battleTarget)
        assertEquals(BattleTarget("s2", "run-s2"), destination)
    }

    @Test fun returningFromBattleToCheckInsKeepsOnlySquadSelectionAndRefetchesRun() {
        val backend = Backend()
        val model = model(backend)
        model.refreshRaidHome(); model.selectRaidSquad("s2"); model.openRaidFromLobby("s2")
        model.returnToCheckIns()
        assertEquals(SquadPanelState(), model.squadPanel.value)
        assertEquals("s2", model.raidHome.value.selectedSquadId)
        assertEquals("active", model.raidHome.value.lobby?.phase)
        assertEquals("run-s2", model.raidHome.value.lobby?.runId)
        assertNull(raidLobbyContent(model.raidHome.value.lobby).action)
        model.openRaidFromLobby("s2")
        assertEquals("run-s2", model.squadPanel.value.raid.battleTarget?.runId)
    }

    @Test fun cancellingRequiresConfirmationAndInvalidatesOtherClientsOldChoices() {
        val backend = Backend()
        val a = model(backend)
        val b = model(backend, login = "member")
        a.openRaidFromLobby("s1"); b.openRaidFromLobby("s1")
        a.askCancelRaidPreparation(true)
        assertNotNull(a.squadPanel.value.cancelPreparation)
        assertEquals(0, backend.cancelCalls)
        a.askCancelRaidPreparation(false)
        a.confirmCancelRaidPreparation()
        assertEquals(0, backend.cancelCalls)
        a.askCancelRaidPreparation(true)
        backend.cancelGate = CompletableDeferred()
        a.confirmCancelRaidPreparation(); a.confirmCancelRaidPreparation()
        assertEquals(1, backend.cancelCalls)
        backend.cancelGate!!.complete(Unit)
        assertEquals("none", a.squadPanel.value.lobby?.phase)
        b.refreshRaidReadiness()
        assertFalse(b.squadPanel.value.raid.open)
        assertNull(b.squadPanel.value.raid.saved)
        b.chooseRaidParticipation(true)
        assertEquals(0, backend.choices)
        assertEquals("none", b.squadPanel.value.lobby?.phase)
    }

    @Test fun lostCancelReplyIsReadBackAndUnknownReplyNeverAllowsOldConfirmation() {
        val backend = Backend().apply { dropCancel = true }
        val model = model(backend)
        model.openRaidFromLobby("s1"); model.askCancelRaidPreparation(true); model.confirmCancelRaidPreparation()
        assertEquals("none", model.squadPanel.value.lobby?.phase)
        backend.phases["s1"] = "preparing"; backend.failAfterCancel = false
        model.openRaidFromLobby("s1")
        model.askCancelRaidPreparation(true)
        backend.failAfterCancel = true
        model.confirmCancelRaidPreparation()
        assertNull(model.squadPanel.value.lobby)
        assertFalse(model.squadPanel.value.raid.open)
        assertTrue(model.squadPanel.value.message.orEmpty().contains("结果未确认"))
    }

    @Test fun staleCancellationApprovalCannotCancelNewConfiguration() {
        val backend = Backend()
        val model = model(backend)
        model.openRaidFromLobby("s1"); model.askCancelRaidPreparation(true)
        backend.latestVersion = 2
        model.confirmCancelRaidPreparation()
        assertEquals("preparing", backend.phases["s1"])
        assertEquals(2, model.squadPanel.value.lobby?.version)
        assertEquals(1, backend.cancelCalls)
    }

    @Test fun settlementTargetsAndNewRoundUseFreshPreparationIdentity() {
        val backend = Backend()
        val model = model(backend)
        backend.phases["s1"] = "settling"
        model.openRaidFromLobby("s1", createNew = true)
        assertFalse(model.squadPanel.value.raid.open)
        model.openRaidFromLobby("s1")
        assertEquals(BattleTarget("s1", "run-s1", "settling"), model.squadPanel.value.raid.battleTarget)
        backend.phases["s1"] = "completed"
        model.openRaidFromLobby("s1")
        assertTrue(model.squadPanel.value.raid.open)
        assertNull(model.squadPanel.value.raid.battleTarget)
        assertNull(model.squadPanel.value.raid.saved)
        model.openRaidFromLobby("s1", createNew = true)
        assertNull(model.squadPanel.value.raid.saved)
        assertNull(model.squadPanel.value.raid.battleTarget)
        model.saveRaidPreparation()
        assertNull(backend.lastSaved?.preparationId)
        assertNull(backend.lastSaved?.expectedVersion)
    }

    @Test fun leaderCanBackOutThenSaveAndConfirmOnceWhileMemberOnlySeesReadiness() {
        val backend = Backend().apply { phases["s1"] = "none" }
        val leader = model(backend)
        leader.openRaidFromLobby("s1")
        assertTrue(leader.squadPanel.value.raid.open)
        assertFalse(leader.squadPanel.value.raid.configuring)
        leader.openRaidConfiguration("template")
        leader.setRaidDifficulty("hard")
        leader.closeRaidConfiguration()
        assertNull(backend.lastSaved)
        assertEquals("normal", leader.squadPanel.value.raid.difficulty)
        leader.openRaidConfiguration("template")
        leader.setRaidDifficulty("hard")
        leader.saveRaidPreparation()
        assertEquals("hard", backend.lastSaved?.difficulty)
        assertEquals(1, backend.choices)
        assertFalse(leader.squadPanel.value.raid.configuring)
        assertNotNull(leader.squadPanel.value.raid.readiness)
        val member = model(backend, login = "member")
        member.openRaidFromLobby("s1")
        member.openRaidConfiguration("template")
        assertFalse(member.squadPanel.value.raid.configuring)
        assertNotNull(member.squadPanel.value.raid.readiness)
        assertEquals(1, backend.choices)
    }

    @Test fun expiredSessionInParallelLobbyLookupClearsAccountWithoutCancellingParent() {
        val backend = Backend()
        val leader = model(backend)
        backend.unauthorized = true
        leader.refreshRaidHome()
        assertNull(leader.state.value.email)
        assertTrue(leader.raidHome.value.squads.isEmpty())
        assertTrue(scope.isActive)
    }

    @Test fun failedReadIsNotNoRunAndRetryReturnsServerState() {
        val backend = Backend().apply { failure = true }
        val model = model(backend)
        model.refreshRaidHome()
        assertNull(model.raidHome.value.lobby)
        assertNotNull(model.raidHome.value.message)
        assertNull(raidLobbyContent(model.raidHome.value.lobby).action)
        backend.failure = false
        model.refreshRaidHome()
        assertEquals("preparing", model.raidHome.value.lobby?.phase)
    }

    @Test fun logoutClearsSelectionAndLateOldAccountNavigation() {
        val backend = Backend()
        val selection = Selection()
        val model = model(backend, selection = selection)
        model.refreshRaidHome(); model.selectRaidSquad("s2")
        backend.pending["s2"] = CompletableDeferred()
        model.openRaidFromLobby("s2")
        model.signOut(); model.login("member", "password123")
        backend.pending.getValue("s2").complete(lobby("active", "old-run"))
        assertEquals(SquadPanelState(), model.squadPanel.value)
        assertNull(selection.id)
        assertNull(model.raidHome.value.selectedSquadId)
        assertNull(model.raidHome.value.lobby)
    }

    @Test fun wrongRunOverviewIsDiscardedAndDoesNotChangeAuthorizedTarget() {
        val backend = Backend().apply { wrongOverview = true }
        val model = model(backend)
        model.openRaidFromLobby("s2")
        assertEquals("run-s2", model.squadPanel.value.raid.battleTarget?.runId)
        assertNull(model.squadPanel.value.runOverview)
        assertNotNull(model.squadPanel.value.message)
    }

    private fun riskState(midnight: String? = "2026-12-18T16:00:00Z", missed: Int = 1): RaidPreparationState {
        val backend = Backend()
        val ready = RaidReadiness(backend.prep("s1"), true, emptyList(), true, true, null,
            RaidPreview(16, 1, listOf(RaidCharacter("s1-a", 2, 18, 7, 5), RaidCharacter("s1-b", 1, 16, 6, 4)),
                midnight, if (midnight != null) RaidRisk(missed, missed * 2, 0) else null, "2026-12-19T08:00:00Z"), null)
        return RaidPreparationState(saved = ready.preparation, readiness = ready)
    }

    @Test fun riskUsesBeijingTimesAndMakesForecastAndActualDamageDistinct() {
        val content = raidRiskContent(riskState())
        assertEquals("2026-12-19 00:00", content.midnight)
        assertTrue(content.deadline.contains("2026-12-19 16:00"))
        assertTrue(content.personal.contains("预计漏打 1 项"))
        assertTrue(content.personal.contains("预计夜袭伤害 2"))
        assertTrue(content.notice.contains("不代表已扣血"))
        assertTrue(content.notice.contains("打卡后返回并刷新"))
    }

    @Test fun noMidnightIsExplicitButMissingPreviewNeverMeansNoNightAttack() {
        assertEquals("本场无夜袭", raidRiskContent(riskState(midnight = null)).midnight)
        val missing = raidRiskContent(RaidPreparationState())
        assertFalse(missing.available)
        assertTrue(missing.notice.contains("不代表没有夜袭"))
        assertFalse(missing.midnight.contains("无夜袭"))
        assertTrue(raidRiskContent(riskState(missed = 0)).personal.contains("预计夜袭伤害 0"))
    }

    @Test fun lobbyAndOverviewParsersPreserveIdentityAndOptionalFields() {
        val parsed = parseRaidLobby("""{"phase":"active","preparationId":null,"version":null,"runId":"run",
            "canCreate":false,"canConfigure":false,"canChoose":false,"canStart":false,"canCancel":false}""")
        assertEquals("run", parsed.runId)
        assertNull(parsed.preparationId)
        assertFalse(parsed.canCreate)
        val overview = parseRaidRunOverview("""{"runId":"run","phase":"completed","endsAt":"2026-12-19T08:00:00Z",
            "endReason":"Victory","boss":{"name":"Habits守护者","currentHp":0,"maxHp":16}}""")
        assertEquals("Victory", overview.endReason)
        assertEquals(0, overview.bossHp)
    }
}
