package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test

class Issue194RaidPreparationTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val auth = object : AuthRepository {
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String) = AuthSession(email, "token")
        override suspend fun currentAccount(accessToken: String) = "leader@example.test"
        override suspend fun logout(accessToken: String) = Unit
    }

    @Test fun leaderSavesReadsBackAndReopensSameConfiguration() {
        val squads = Squads()
        val raids = Raids()
        val model = HomeViewModel(auth, scope, squadRepository = squads, raidRepository = raids)
        model.login("leader@example.test", "password123")
        model.loadSquads()
        model.openSquad("s1")
        model.openRaidPreparation()
        assertEquals("s1", model.squadPanel.value.raid.squadId)
        assertEquals(setOf("m1", "m2"), model.squadPanel.value.raid.participantIds)
        model.setRaidDuration(2880)
        model.setRaidDifficulty("hard")
        model.saveRaidPreparation()
        assertEquals("s1", raids.lastSquad)
        assertEquals(2880, raids.saved["s1"]?.durationMinutes)
        assertEquals("hard", model.squadPanel.value.raid.saved?.difficulty)
        assertEquals(1, model.squadPanel.value.raid.saved?.version)
        model.closeRaidPreparation()
        model.openRaidPreparation()
        assertEquals(2880, model.squadPanel.value.raid.durationMinutes)
        assertEquals("hard", model.squadPanel.value.raid.difficulty)
        assertEquals(1, model.squadPanel.value.raid.saved?.version)
    }

    @Test fun staleSaveLoadsServerVersionWithoutRetryOrOverwrite() {
        val squads = Squads()
        val raids = Raids()
        val model = HomeViewModel(auth, scope, squadRepository = squads, raidRepository = raids)
        model.login("leader@example.test", "password123")
        model.loadSquads()
        model.openSquad("s1")
        model.openRaidPreparation()
        model.saveRaidPreparation()
        raids.saved["s1"] = raids.saved.getValue("s1").copy(version = 2, difficulty = "hard")
        model.setRaidDuration(4320)
        model.saveRaidPreparation()
        assertEquals(2, raids.writes)
        assertEquals(2, model.squadPanel.value.raid.saved?.version)
        assertEquals("hard", model.squadPanel.value.raid.difficulty)
        assertTrue(model.squadPanel.value.raid.conflict)
        assertTrue(model.squadPanel.value.raid.message.orEmpty().contains("核对"))
        model.saveRaidPreparation()
        assertEquals(2, raids.writes)
        model.acknowledgeRaidConflict()
        model.setRaidDuration(4320)
        model.saveRaidPreparation()
        assertEquals(3, model.squadPanel.value.raid.saved?.version)
    }

    @Test fun switchingSquadsClearsPreviousOptionAndMembersCannotSave() {
        val squads = Squads()
        val raids = Raids()
        val model = HomeViewModel(auth, scope, squadRepository = squads, raidRepository = raids)
        model.login("leader@example.test", "password123")
        model.loadSquads()
        model.openSquad("s1")
        model.openRaidPreparation()
        assertEquals("template-s1", model.squadPanel.value.raid.templateId)
        model.closeRaidPreparation()
        model.closeSquadDetail()
        model.openSquad("s2")
        assertNull(model.squadPanel.value.raid.templateId)
        model.openRaidPreparation()
        assertEquals("template-s2", model.squadPanel.value.raid.templateId)
        model.saveRaidPreparation()
        assertEquals(0, raids.writes)
    }

    private class Squads : SquadRepository {
        override suspend fun squads(token: String, page: Int) = SquadPage(listOf(squad("s1"), squad("s2")))
        override suspend fun squad(token: String, id: String) = squad(id)
        private fun squad(id: String) = SquadInfo(id, id, "", "private", 5, 2, 1,
            id == "s1", id == "s1", if (id == "s1") "Leader" else "Member")
        override suspend fun members(token: String, id: String, page: Int) = SquadMembersPage(
            listOf(SquadMember("m1", "Leader", "队长", null, id == "s1"),
                SquadMember("m2", "Member", "队友", null, id != "s1")))
        override suspend fun currentInvitation(token: String, id: String): SquadInvitation = throw ApiFailure(404)
        override suspend fun updateSquad(token: String, changes: SquadInfo) = Unit
        override suspend fun disbandSquad(token: String, id: String, expectedVersion: Int) = Unit
    }

    private class Raids : RaidPreparationRepository {
        override suspend fun raidReadiness(token: String, squadId: String): RaidReadiness =
            throw ApiFailure(404, "raid_preparation_not_found")
        val saved = mutableMapOf<String, RaidPreparation>()
        var writes = 0
        var lastSquad: String? = null
        override suspend fun raidOptions(token: String, squadId: String) = listOf(RaidOption(
            "template-$squadId", 1, "Habits守护者", true, emptyList(), 2,
            listOf("defeat-boss"), RaidDuration(1440, 10080, 1440), listOf("normal", "hard")))
        override suspend fun raidPreparation(token: String, squadId: String) = saved[squadId]
        override suspend fun saveRaidPreparation(token: String, squadId: String, input: RaidPreparationInput): RaidPreparation {
            writes++
            lastSquad = squadId
            val previous = saved[squadId]
            if (previous?.version != input.expectedVersion || previous?.preparationId != input.preparationId)
                throw ApiFailure(409, "raid_preparation_stale")
            val next = RaidPreparation("prep-$squadId", (previous?.version ?: 0) + 1,
                input.templateId, input.templateVersion, input.objective, input.durationMinutes,
                input.difficulty, 0, input.participantMembershipIds.map { RaidPreparationMember(it, null) })
            saved[squadId] = next
            return next
        }
    }
}
