package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class Issue163175195Test {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private open class Auth : AuthRepository {
        var profile = ProfileShowcase("a@example.test")
        var fail = false
        var failLogout = false
        var pending: CompletableDeferred<ProfileShowcase>? = null
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String) = AuthSession(email, email)
        override suspend fun currentAccount(accessToken: String) = accessToken
        override suspend fun profileShowcase(accessToken: String): ProfileShowcase {
            if (fail) throw IOException()
            return pending?.await() ?: profile
        }
        override suspend fun logout(accessToken: String) { if (failLogout) throw IOException() }
    }

    @Test fun threeProfileResponsesMapAllGrowthFieldsIncludingLongAndNull() {
        for ((level, total, earned, required, remaining, max) in listOf(
            Growth(1, 0, 0, 100, 100, false), Growth(2, 140, 40, 150, 110, false),
            Growth(3, 3000000000, 2999999750, null, null, true))) {
            val profile = parseProfileShowcase("""{"email":"a@example.test","level":$level,
                "experience":$total,"experienceInLevel":$earned,"experienceRequiredForLevelUp":$required,
                "experienceRemainingForLevelUp":$remaining,"isMaxLevel":$max}""")
            val auth = Auth().apply { this.profile = profile }
            val model = HomeViewModel(auth, scope)
            model.login("a@example.test", "password123")
            model.refreshProfile()
            assertEquals(level, model.state.value.showcase?.level)
            assertEquals(total, model.state.value.showcase?.experience)
            assertEquals(earned, model.state.value.showcase?.experienceInLevel)
            assertEquals(required, model.state.value.showcase?.experienceRequiredForLevelUp)
            assertEquals(remaining, model.state.value.showcase?.experienceRemainingForLevelUp)
            assertEquals(max, model.state.value.showcase?.isMaxLevel)
        }
    }
    private data class Growth(val level: Int, val total: Long, val earned: Long,
        val required: Long?, val remaining: Long?, val max: Boolean)

    @Test fun profileRefreshShowsUpgradeAndFailureKeepsTrustedValueAndLogoutClears() {
        val auth = Auth()
        val model = HomeViewModel(auth, scope)
        model.login("a@example.test", "password123")
        model.refreshProfile()
        auth.profile = auth.profile.copy(level = 2, experience = 140, experienceInLevel = 40,
            experienceRequiredForLevelUp = 150, experienceRemainingForLevelUp = 110)
        model.refreshProfile()
        assertEquals(2, model.state.value.showcase?.level)
        auth.fail = true
        model.refreshProfile()
        assertEquals(auth.profile, model.state.value.showcase)
        assertNotNull(model.state.value.message)
        model.signOut()
        assertNull(model.state.value.showcase)
    }

    @Test fun oldProfileResponseCannotOverwriteNewAccount() {
        val auth = Auth()
        val plans = Plans()
        val pending = CompletableDeferred<ProfileShowcase>()
        val model = HomeViewModel(auth, scope, planRepository = plans)
        model.login("a@example.test", "password123")
        auth.pending = pending
        model.refreshProfile()
        plans.unauthorized = true
        model.loadActionPointLedger()
        assertNull(model.state.value.email)
        auth.pending = null
        model.login("b@example.test", "password123")
        pending.complete(auth.profile.copy(level = 7))
        assertNull(model.state.value.showcase)
        assertEquals("b@example.test", model.state.value.email)
    }

    @Test fun threeLedgerResponsesHaveCorrectDirectionNameAndSources() {
        val rows = listOf(
            """{"id":"1","checkInId":"c1","direction":"Credit","amount":3,"reason":"CheckInCompleted"}""",
            """{"id":"2","checkInId":"c1","direction":"Debit","amount":3,"reason":"CheckInWithdrawn"}""",
            """{"id":"3","checkInId":null,"raidRunId":"r1","raidActionId":"a1","direction":"Debit","amount":1,"reason":"RaidAction"}""")
        val expected = listOf("打卡收入", "打卡撤回冲销", "副本行动消费")
        rows.forEachIndexed { index, row ->
            val raw = row.dropLast(1) + ",\"postedAtUtc\":\"2026-12-18T12:00:00Z\",\"ruleVersion\":1}"
            val page = parseActionPointLedger("""{"items":[$raw],"page":1,"pageSize":20,"totalCount":1,"hasMore":false}""")
            val item = page.items.single().toListItem()
            assertEquals(expected[index], item.displayName)
            assertEquals(if (index == 0) "Credit" else "Debit", item.direction)
            assertEquals("2026-12-18T12:00:00Z", item.postedAtUtc)
            if (index == 2) {
                assertNull(item.source?.checkInId)
                assertEquals("r1", item.source?.raidRunId)
                assertEquals("a1", item.source?.raidActionId)
            } else assertEquals("c1", item.source?.checkInId)
        }
    }

    private class Plans : HabitPlanRepository by ServerRepository() {
        var fail = false
        var unauthorized = false
        var pending: CompletableDeferred<ActionPointLedgerPage>? = null
        val entry = ActionPointEntry("1", null, "Debit", 1, "RaidAction", "time", 1, "run", "action")
        override suspend fun actionPointLedger(token: String, page: Int, pageSize: Int): ActionPointLedgerPage {
            if (unauthorized) throw ApiFailure(401)
            if (fail) throw IOException()
            return pending?.await() ?: ActionPointLedgerPage(
                if (page == 1) listOf(entry) else listOf(entry, entry.copy(id = "2")), page, pageSize, 2, page == 1)
        }
    }

    @Test fun ledgerLoadingFailureRetryDedupAndAccountIsolation() {
        val plans = Plans()
        val model = HomeViewModel(Auth(), scope, planRepository = plans)
        model.login("a@example.test", "password123")
        plans.fail = true
        model.loadActionPointLedger()
        assertFalse(model.actionPointLedger.value.isEmpty)
        assertFalse(model.actionPointLedger.value.loaded)
        assertNotNull(model.actionPointLedger.value.message)
        plans.fail = false
        model.loadActionPointLedger()
        plans.fail = true
        model.loadActionPointLedger(true)
        assertEquals(1, model.actionPointLedger.value.page)
        assertEquals(1, model.actionPointLedger.value.items.size)
        plans.fail = false
        model.loadActionPointLedger(true)
        assertEquals(listOf("1", "2"), model.actionPointLedger.value.items.map { it.id })
        val pending = CompletableDeferred<ActionPointLedgerPage>()
        plans.pending = pending
        model.loadActionPointLedger()
        assertTrue(model.actionPointLedger.value.loading)
        model.signOut()
        model.login("b@example.test", "password123")
        pending.complete(ActionPointLedgerPage(listOf(plans.entry)))
        assertEquals(ActionPointLedgerState(), model.actionPointLedger.value)
        plans.pending = CompletableDeferred<ActionPointLedgerPage>().apply { complete(ActionPointLedgerPage()) }
        model.loadActionPointLedger()
        assertTrue(model.actionPointLedger.value.isEmpty)
    }

    @Test fun failedRefreshRetriesFirstPageWhileFailedPaginationRetriesNextPage() {
        val plans = Plans()
        val model = HomeViewModel(Auth(), scope, planRepository = plans)
        model.login("a@example.test", "password123")
        model.loadActionPointLedger()
        plans.fail = true
        model.loadActionPointLedger()
        assertFalse(model.actionPointLedger.value.retryLoadMore)
        assertFalse(model.actionPointLedger.value.loading)
        assertEquals(1, model.actionPointLedger.value.items.size)
        plans.fail = false
        model.loadActionPointLedger(model.actionPointLedger.value.retryLoadMore)
        assertEquals(1, model.actionPointLedger.value.page)
        plans.fail = true
        model.loadActionPointLedger(true)
        assertTrue(model.actionPointLedger.value.retryLoadMore)
        plans.fail = false
        model.loadActionPointLedger(model.actionPointLedger.value.retryLoadMore)
        assertEquals(2, model.actionPointLedger.value.page)
    }

    @Test fun failedLogoutDoesNotLeaveInvalidatedLedgerRequestStuckLoading() {
        val plans = Plans()
        val auth = Auth().apply { failLogout = true }
        val model = HomeViewModel(auth, scope, planRepository = plans)
        model.login("a@example.test", "password123")
        plans.pending = CompletableDeferred()
        model.loadActionPointLedger()
        model.signOut()
        assertFalse(model.actionPointLedger.value.loading)
        plans.pending!!.complete(ActionPointLedgerPage(listOf(plans.entry)))
        assertFalse(model.actionPointLedger.value.loaded)
        plans.pending = null
        model.loadActionPointLedger()
        assertTrue(model.actionPointLedger.value.loaded)
    }

    private class Squads : SquadRepository {
        override suspend fun squads(token: String, page: Int) = SquadPage()
        override suspend fun squad(token: String, id: String) = SquadInfo(id, "team", "", "private", 5, 2, 1, false, false, "Member")
        override suspend fun members(token: String, id: String, page: Int) = SquadMembersPage(
            listOf(SquadMember("me", "Member", "乙", null, true)))
        override suspend fun updateSquad(token: String, changes: SquadInfo) = Unit
        override suspend fun disbandSquad(token: String, id: String, expectedVersion: Int) = Unit
    }
    private class Raids : RaidPreparationRepository {
        var saved = RaidPreparation("prep", 1, "template", 1, "defeat-boss", 1440, "normal", 0,
            listOf(RaidPreparationMember("me", null)))
        var failChoice = false
        var failRead = false
        var pending: CompletableDeferred<Unit>? = null
        var pendingRead: CompletableDeferred<RaidReadiness>? = null
        var writes = 0
        override suspend fun raidOptions(token: String, squadId: String) = emptyList<RaidOption>()
        override suspend fun raidPreparation(token: String, squadId: String) = saved
        override suspend fun saveRaidPreparation(token: String, squadId: String, input: RaidPreparationInput) = saved
        override suspend fun raidReadiness(token: String, squadId: String): RaidReadiness {
            if (failRead) throw IOException()
            return pendingRead?.await() ?: RaidReadiness(saved, false, emptyList(), false, true, null, null,
                RaidAffordability(false, true, false, true))
        }
        override suspend fun chooseRaidParticipation(token: String, squadId: String, preparationId: String, version: Int, participating: Boolean) {
            writes++
            pending?.await()
            if (failChoice) throw IOException()
            if (version != saved.version) throw ApiFailure(409, "raid_reconfirmation_required")
            saved = saved.copy(readyCount = if (participating) 1 else 0,
                members = listOf(RaidPreparationMember("me", participating)))
        }
    }
    private fun raidModel(raids: Raids): HomeViewModel = HomeViewModel(Auth(), scope,
        squadRepository = Squads(), raidRepository = raids).also {
        it.login("a@example.test", "password123"); it.openSquadRaid("s1"); it.refreshRaidReadiness()
    }

    @Test fun participationIsNeverOptimisticAndReadsBackAfterConfirmAndCancel() {
        val raids = Raids()
        val model = raidModel(raids)
        val pending = CompletableDeferred<Unit>()
        raids.pending = pending
        model.chooseRaidParticipation(true)
        assertTrue(model.squadPanel.value.raid.busy)
        assertNull(model.squadPanel.value.raid.readiness)
        assertEquals(0, model.squadPanel.value.raid.saved?.readyCount)
        model.closeRaidPreparation()
        assertTrue(model.squadPanel.value.raid.open)
        model.chooseRaidParticipation(true)
        assertEquals(1, raids.writes)
        pending.complete(Unit)
        assertEquals(1, model.squadPanel.value.raid.saved?.readyCount)
        model.chooseRaidParticipation(false)
        assertEquals(false, model.squadPanel.value.raid.readiness?.preparation?.members?.single()?.participating)
    }

    @Test fun failedChoiceOrReadbackIsUnknownAndRetryRecovers() {
        val raids = Raids()
        val model = raidModel(raids)
        raids.failChoice = true
        model.chooseRaidParticipation(true)
        assertNull(model.squadPanel.value.raid.readiness)
        assertNotNull(model.squadPanel.value.raid.message)
        raids.failChoice = false
        model.refreshRaidReadiness()
        raids.failRead = true
        model.chooseRaidParticipation(true)
        assertNull(model.squadPanel.value.raid.readiness)
        raids.failRead = false
        model.refreshRaidReadiness()
        assertEquals(1, model.squadPanel.value.raid.saved?.readyCount)
    }

    @Test fun staleConfirmationAndForegroundRequireNewVersionConfirmation() {
        val raids = Raids()
        val model = raidModel(raids)
        model.chooseRaidParticipation(true)
        raids.saved = raids.saved.copy(version = 2, readyCount = 0, members = listOf(RaidPreparationMember("me", null)))
        model.chooseRaidParticipation(true)
        assertEquals(2, model.squadPanel.value.raid.saved?.version)
        assertNull(model.squadPanel.value.raid.readiness?.preparation?.members?.single()?.participating)
        assertTrue(model.squadPanel.value.raid.message.orEmpty().contains("重新确认"))
        model.chooseRaidParticipation(true)
        raids.saved = raids.saved.copy(version = 3, readyCount = 0, members = listOf(RaidPreparationMember("me", null)))
        model.onForeground()
        assertEquals(3, model.squadPanel.value.raid.saved?.version)
        assertEquals(0, model.squadPanel.value.raid.saved?.readyCount)
    }

    @Test fun lateReadinessCannotReappearAfterSwitchingAccount() {
        val raids = Raids()
        val model = raidModel(raids)
        val old = model.squadPanel.value.raid.readiness!!
        raids.pendingRead = CompletableDeferred()
        model.refreshRaidReadiness()
        model.signOut()
        model.login("b@example.test", "password123")
        raids.pendingRead!!.complete(old)
        assertEquals(SquadPanelState(), model.squadPanel.value)
    }

    @Test fun previewParsesCharactersRiskAffordabilityAndNulls() {
        val preparation = """{"preparationId":"p","version":2,"templateId":"t","templateVersion":1,
            "objective":"defeat-boss","durationMinutes":1440,"difficulty":"normal","readyCount":2,
            "members":[{"membershipId":"me","participating":true}]}"""
        val raw = """{"preparation":$preparation,"canStart":false,"canConfigure":false,"canChoose":true,
            "runId":null,"blockers":[],"canAfford":{"attack":false,"defense":true,"support":false,"rescue":true},
            "preview":{"bossMaxHp":16,"bossDefense":1,"characters":[
                {"membershipId":"me","level":2,"maxHp":18,"attack":7,"defense":5},
                {"membershipId":"other","level":1,"maxHp":16,"attack":6,"defense":4}],
                "nextMidnight":"2026-12-18T16:00:00Z","myRisk":{"missedHabits":1,"nightDamage":2,"shield":0}}}"""
        val result = parseRaidReadiness(raw)
        assertEquals(2, result.preview?.characters?.size)
        assertEquals(7, result.preview?.characters?.first()?.attack)
        assertEquals(RaidRisk(1, 2, 0), result.preview?.myRisk)
        assertEquals(false, result.canAfford?.attack)
        val nulls = parseRaidReadiness(raw.replace("\"myRisk\":{\"missedHabits\":1,\"nightDamage\":2,\"shield\":0}", "\"myRisk\":null"))
        assertNull(nulls.preview?.myRisk)
    }
}
