package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test

class Issue197RaidSelectionTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val auth = object : AuthRepository {
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String) = AuthSession(email, "token")
        override suspend fun currentAccount(accessToken: String) = "leader@example.test"
        override suspend fun logout(accessToken: String) = Unit
    }

    @Test fun lobbyShowsLeaderAndDirectEntranceKeepsSelectedSquad() {
        val model = HomeViewModel(auth, scope, squadRepository = Squads(), raidRepository = Raids())
        model.login("leader@example.test", "password123")
        model.loadSquads()
        assertEquals("小队长", model.squadPanel.value.leaderNames["s1"])
        model.openSquadRaid("s1")
        assertEquals("s1", model.squadPanel.value.selected?.id)
        assertTrue(model.squadPanel.value.raid.open)
        assertEquals(3, model.squadPanel.value.raid.options.single().minimumLevel)
        assertEquals(5, model.squadPanel.value.raid.options.single().costs.attack)
        assertTrue(model.squadPanel.value.raid.canSave("Leader"))
    }

    @Test fun memberCannotSaveAndDurationIsServerDriven() {
        val model = HomeViewModel(auth, scope, squadRepository = Squads(), raidRepository = Raids())
        model.login("leader@example.test", "password123")
        model.openSquadRaid("s2")
        assertFalse(model.squadPanel.value.raid.canSave("Member"))
        model.closeRaidPreparation()
        model.closeSquadDetail()
        model.openSquadRaid("s1")
        model.setRaidDuration(45)
        assertFalse(model.squadPanel.value.raid.canSave("Leader"))
        model.setRaidDuration(60)
        assertTrue(model.squadPanel.value.raid.canSave("Leader"))
        model.setRaidDuration(120)
        assertTrue(model.squadPanel.value.raid.canSave("Leader"))
    }

    @Test fun saveFailureRetainsSelectionAndDisabledReasonsRemainVisible() {
        val raids = Raids()
        raids.failSave = true
        val model = HomeViewModel(auth, scope, squadRepository = Squads(), raidRepository = raids)
        model.login("leader@example.test", "password123")
        model.openSquadRaid("s1")
        assertEquals("人数不足", raidDisabledReasonLabel("insufficient_players"))
        assertEquals("等级不足", raidDisabledReasonLabel("insufficient_level"))
        model.setRaidDifficulty("hard")
        model.saveRaidPreparation()
        assertTrue(model.squadPanel.value.raid.open)
        assertEquals("template", model.squadPanel.value.raid.templateId)
        assertEquals("hard", model.squadPanel.value.raid.difficulty)
        assertNotNull(model.squadPanel.value.raid.message)
    }

    private class Squads : SquadRepository {
        override suspend fun squads(token: String, page: Int) = SquadPage(listOf(squad("s1"), squad("s2")))
        override suspend fun squad(token: String, id: String) = squad(id)
        private fun squad(id: String) = SquadInfo(id, id, "", "private", 5, 2, 1,
            id == "s1", id == "s1", if (id == "s1") "Leader" else "Member")
        override suspend fun members(token: String, id: String, page: Int) = SquadMembersPage(
            listOf(SquadMember("m1", "Leader", "小队长", null, id == "s1"),
                SquadMember("m2", "Member", "队友", null, id == "s2")))
        override suspend fun currentInvitation(token: String, id: String): SquadInvitation = throw ApiFailure(404)
        override suspend fun updateSquad(token: String, changes: SquadInfo) = Unit
        override suspend fun disbandSquad(token: String, id: String, expectedVersion: Int) = Unit
    }

    private class Raids : RaidPreparationRepository {
        override suspend fun raidReadiness(token: String, squadId: String): RaidReadiness =
            throw ApiFailure(404, "raid_preparation_not_found")
        var failSave = false
        override suspend fun raidOptions(token: String, squadId: String) = listOf(RaidOption(
            "template", 1, "守护者", true, emptyList(), 2,
            listOf("defeat-boss"), RaidDuration(30, 120, 30), listOf("normal", "hard"),
            minimumLevel = 3, costs = RaidCosts(5, 4, 3, 2)))
        override suspend fun raidPreparation(token: String, squadId: String): RaidPreparation? = null
        override suspend fun saveRaidPreparation(token: String, squadId: String, input: RaidPreparationInput): RaidPreparation {
            if (failSave) throw IOException("offline")
            return RaidPreparation("prep", 1, input.templateId, input.templateVersion, input.objective,
                input.durationMinutes, input.difficulty, 0, input.participantMembershipIds.map { RaidPreparationMember(it, null) })
        }
    }
}
