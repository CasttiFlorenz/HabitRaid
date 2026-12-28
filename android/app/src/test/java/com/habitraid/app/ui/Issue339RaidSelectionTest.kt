package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test

class Issue339RaidSelectionTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val auth = object : AuthRepository {
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String) = AuthSession(email, "token")
        override suspend fun currentAccount(accessToken: String) = "leader@example.test"
        override suspend fun logout(accessToken: String) = Unit
    }

    @Test fun newSelectionUsesTimedContributionAndFreezesAfterStart() {
        val raids = Raids().apply { saved = null }
        val model = HomeViewModel(auth, scope, squadRepository = Squads(), raidRepository = raids)
        model.login("leader@example.test", "password123")
        model.openSquadRaid("s1")
        assertEquals("timed-contribution", model.squadPanel.value.raid.objective)
        model.setRaidDifficulty("hard")
        model.setRaidDuration(60)
        model.saveRaidPreparation()
        val state = model.squadPanel.value.raid
        assertEquals("hard", state.saved?.difficulty)
        assertEquals(60, state.saved?.durationMinutes)
        assertEquals(200, state.saved?.challenge?.experiencePercent)
        assertEquals("夜袭伤害 8 点，经验倍率 ×2", raidChallengeSummary(state.saved!!.challenge!!))
        assertEquals("×2.5", raidExperienceMultiplier(250))
        assertEquals("×1", raidExperienceMultiplier(100))
        val started = state.copy(readiness = RaidReadiness(state.saved!!, false, listOf("already_started"),
            true, false, "run", null, null))
        assertFalse(started.canEdit("Leader"))
        assertFalse(started.canSave("Leader"))
        assertFalse(state.canEdit("Member"))
        raids.started = true
        model.refreshRaidReadiness()
        model.setRaidDifficulty("normal")
        model.setRaidDuration(120)
        model.saveRaidPreparation()
        assertEquals("hard", model.squadPanel.value.raid.difficulty)
        assertEquals(60, model.squadPanel.value.raid.durationMinutes)
        assertEquals(60, raids.saved!!.durationMinutes)
    }

    @Test fun missingChallengeMetadataNeverFallsBackToBossHp() {
        val raids = Raids().apply { saved = null; includeStats = false }
        val model = HomeViewModel(auth, scope, squadRepository = Squads(), raidRepository = raids)
        model.login("leader@example.test", "password123")
        model.openSquadRaid("s1")
        model.openRaidConfiguration("template")
        assertEquals("timed-contribution", model.squadPanel.value.raid.objective)
        model.selectRaidOption("template")
        val state = model.squadPanel.value.raid
        assertEquals("timed-contribution", state.objective)
        assertFalse(state.copy(objective = "defeat-boss").canSave("Leader"))
        assertFalse(state.copy(options = listOf(state.options.single().copy(
            objectives = listOf("defeat-boss")))).canSave("Leader"))
    }

    @Test fun legacyPreparationMustBeResavedByLeaderAndCancelKeepsOriginal() {
        val raids = Raids().apply { saved = saved!!.copy(objective = "defeat-boss", challenge = null) }
        val original = raids.saved
        val model = HomeViewModel(auth, scope, squadRepository = Squads(), raidRepository = raids)
        model.login("leader@example.test", "password123")
        model.openSquadRaid("s1")
        model.refreshRaidReadiness()
        val old = model.squadPanel.value.raid
        assertNull(raidPreparationFeedback(old.copy(readiness = old.readiness!!.copy(canStart = true)), "Leader").start)
        model.openRaidConfiguration("template")
        assertEquals("timed-contribution", model.squadPanel.value.raid.objective)
        assertEquals(original, model.squadPanel.value.raid.saved)
        assertTrue(model.squadPanel.value.raid.canSave("Leader"))
        model.closeRaidConfiguration()
        assertEquals("defeat-boss", model.squadPanel.value.raid.objective)
        model.openRaidConfiguration("template")
        model.saveRaidPreparation()
        assertEquals("timed-contribution", raids.saved?.objective)
        assertEquals(original?.members?.map { it.membershipId }, raids.saved?.members?.map { it.membershipId })
        // Saving also confirms the leader. Other members must reconfirm.
        assertEquals(listOf(true, null), raids.saved!!.members.map { it.participating })
        assertTrue(model.squadPanel.value.raid.requiresReconfirmation)
    }

    @Test fun memberCannotConfirmOrReplaceAnObsoletePreparation() {
        val raids = Raids().apply { saved = saved!!.copy(objective = "defeat-boss", challenge = null) }
        val original = raids.saved
        val model = HomeViewModel(auth, scope, squadRepository = Squads(), raidRepository = raids)
        model.login("leader@example.test", "password123")
        model.openSquadRaid("s2")
        model.refreshRaidReadiness()
        model.openRaidConfiguration("template")
        model.chooseRaidParticipation(true)
        val state = model.squadPanel.value.raid
        assertFalse(state.configuring)
        assertNull(raidPreparationFeedback(state, "Member").confirm)
        assertEquals(original, raids.saved)
    }

    @Test fun legacyActiveRunStillUsesItsOriginalSnapshot() {
        val raids = Raids().apply {
            saved = saved!!.copy(objective = "defeat-boss", challenge = null)
            started = true
        }
        val model = HomeViewModel(auth, scope, squadRepository = Squads(), raidRepository = raids)
        model.login("leader@example.test", "password123")
        model.openSquadRaid("s1")
        model.refreshRaidReadiness()
        model.openRaidConfiguration("template")
        val state = model.squadPanel.value.raid
        assertFalse(state.configuring)
        assertEquals("defeat-boss", state.saved?.objective)
        assertEquals(RaidFeedbackStage.Started, raidPreparationFeedback(state, "Leader").stage)
    }

    @Test fun memberRefreshAndConfirmationFollowLatestLeaderSelection() {
        val raids = Raids()
        val model = HomeViewModel(auth, scope, squadRepository = Squads(), raidRepository = raids)
        model.login("leader@example.test", "password123")
        model.openSquadRaid("s2")
        raids.saved = RaidPreparation("prep", 2, "template", 1, "timed-contribution", 90, "hard", 1,
            listOf(RaidPreparationMember("m1", true), RaidPreparationMember("m2", null)),
            RaidChallenge(1, "hard", 8, 200))
        model.refreshRaidReadiness()
        assertEquals("hard", model.squadPanel.value.raid.difficulty)
        assertEquals(90, model.squadPanel.value.raid.durationMinutes)
        model.chooseRaidParticipation(true)
        assertEquals(true, model.squadPanel.value.raid.saved!!.members.last().participating)
        assertEquals(200, model.squadPanel.value.raid.saved!!.challenge!!.experiencePercent)
    }

    private class Squads : SquadRepository {
        override suspend fun squads(token: String, page: Int) = SquadPage(listOf(squad("s1"), squad("s2")))
        override suspend fun squad(token: String, id: String) = squad(id)
        private fun squad(id: String) = SquadInfo(id, id, "", 5, 2, 1,
            id == "s1", id == "s1", if (id == "s1") "Leader" else "Member")
        override suspend fun members(token: String, id: String, page: Int) = SquadMembersPage(
            listOf(SquadMember("m1", "Leader", "小队长", null, id == "s1"),
                SquadMember("m2", "Member", "队友", null, id == "s2")))
        override suspend fun currentInvitation(token: String, id: String): SquadInvitation = throw ApiFailure(404)
        override suspend fun updateSquad(token: String, changes: SquadInfo) = Unit
        override suspend fun disbandSquad(token: String, id: String, expectedVersion: Int) = Unit
    }

    private class Raids : RaidPreparationRepository {
        var saved: RaidPreparation? = RaidPreparation("prep", 1, "template", 1, "timed-contribution", 30, "normal", 1,
            listOf(RaidPreparationMember("m1", true), RaidPreparationMember("m2", null)),
            RaidChallenge(1, "normal", 3, 100))
        var started = false
        var includeStats = true
        override suspend fun raidReadiness(token: String, squadId: String): RaidReadiness =
            saved?.let { RaidReadiness(it, false, if (started) listOf("already_started") else emptyList(),
                !started, !started, if (started) "run" else null, null, null) }
                ?: throw ApiFailure(404, "raid_preparation_not_found")
        override suspend fun raidOptions(token: String, squadId: String) = listOf(RaidOption(
            "template", 1, "守护者", true, emptyList(), 2,
            listOf("defeat-boss", "timed-contribution"), RaidDuration(30, 120, 30), listOf("normal", "hard"),
            challenges = if (!includeStats) emptyList() else listOf(RaidChallenge(1, "normal", 3, 100), RaidChallenge(1, "hard", 8, 200))))
        override suspend fun raidPreparation(token: String, squadId: String) = saved
        override suspend fun chooseRaidParticipation(token: String, squadId: String, preparationId: String,
            version: Int, participating: Boolean) {
            saved = saved!!.copy(members = saved!!.members.map {
                if (it.membershipId == (if (squadId == "s1") "m1" else "m2")) it.copy(participating = participating) else it
            })
        }
        override suspend fun saveRaidPreparation(token: String, squadId: String, input: RaidPreparationInput): RaidPreparation {
            return RaidPreparation("prep", 1, input.templateId, input.templateVersion, input.objective,
                input.durationMinutes, input.difficulty, 0, input.participantMembershipIds.map { RaidPreparationMember(it, null) },
                RaidChallenge(1, input.difficulty, if (input.difficulty == "hard") 8 else 3,
                    if (input.difficulty == "hard") 200 else 100)).also { saved = it }
        }
    }
}
