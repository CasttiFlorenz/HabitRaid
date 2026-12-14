package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test

class Issue114116Test {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val auth = object : AuthRepository {
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String) = AuthSession(email, "token")
        override suspend fun currentAccount(accessToken: String) = "member@example.test"
        override suspend fun logout(accessToken: String) = Unit
    }

    @Test fun invitationPreviewDoesNotJoinAndFailedJoinRetainsNavigation() {
        val squads = FakeSquads()
        val model = HomeViewModel(auth, scope, squadRepository = squads)
        model.login("member@example.test", "password123")
        model.loadSquads()
        model.updateJoinCode("hr_example")
        model.previewSquadInvitation()
        assertEquals(0, squads.joins)
        assertEquals("Demo", model.squadPanel.value.preview?.name)
        squads.full = true
        model.joinSquad()
        assertEquals(1, squads.joins)
        assertNull(model.squadPanel.value.preview)
        assertTrue(model.squadPanel.value.open)
        assertTrue(model.squadPanel.value.message.orEmpty().contains("已满"))
        assertEquals("hr_example", model.squadPanel.value.joinCode)
    }

    @Test fun createSquadReadsBackSettingsAndRejectsInvalidForm() {
        val squads = FakeSquads()
        val model = HomeViewModel(auth, scope, squadRepository = squads)
        model.login("member@example.test", "password123")
        model.loadSquads()
        model.createSquad(SquadCreationInput("A", "", "private", 1))
        assertEquals(0, squads.creations)
        model.createSquad(SquadCreationInput("Study", "Daily", "public", 4))
        assertEquals(1, squads.creations)
        assertEquals("Study", model.squadPanel.value.selected?.name)
        assertEquals("public", model.squadPanel.value.selected?.visibility)
        assertEquals(4, model.squadPanel.value.selected?.memberLimit)
    }

    @Test fun expiredInvitationShowsClearErrorAndAllowsAnotherCode() {
        val squads = FakeSquads()
        val model = HomeViewModel(auth, scope, squadRepository = squads)
        model.login("member@example.test", "password123")
        model.loadSquads()
        model.updateJoinCode("hr_expired")
        model.previewSquadInvitation()
        assertNull(model.squadPanel.value.preview)
        assertTrue(model.squadPanel.value.message.orEmpty().contains("失效"))
        model.updateJoinCode("hr_example")
        model.previewSquadInvitation()
        assertEquals("Demo", model.squadPanel.value.preview?.name)
    }

    @Test fun joinRetryKeepsRequestIdAfterUncertainNetworkFailure() {
        val squads = FakeSquads()
        val model = HomeViewModel(auth, scope, squadRepository = squads)
        model.login("member@example.test", "password123")
        model.loadSquads()
        model.updateJoinCode("hr_example")
        model.previewSquadInvitation()
        squads.failOnce = true
        model.joinSquad()
        val pending = model.squadPanel.value.pendingJoinRequestId
        assertNotNull(pending)
        assertEquals("Demo", model.squadPanel.value.preview?.name)
        model.joinSquad()
        assertEquals(listOf(pending, pending), squads.joinIds)
        assertEquals(2, model.squadPanel.value.selected?.memberCount)
    }

    @Test fun historyConflictOffersArchiveAndRetainsHabit() {
        val habits = FakeHabits()
        val model = HomeViewModel(auth, scope, habits = habits)
        model.login("member@example.test", "password123")
        model.openHabit(HabitSummary("h1", "Reading", "Archived"))
        model.deleteHabit()
        assertEquals("h1", model.habitDetail.value.habit?.id)
        assertTrue(model.habitDetail.value.showArchiveSuggestion)
        assertFalse(model.habitDetail.value.busy)
        assertEquals(0, habits.deletions)
    }

    @Test fun archivedListIsSeparateFromActiveAndReadFailureKeepsState() {
        val habits = FakeHabits()
        val model = HomeViewModel(auth, scope, habits = habits)
        model.login("member@example.test", "password123")
        model.refreshHabits()
        assertEquals(listOf("Active"), model.habitList.value.items.map { it.name })
        assertEquals(listOf("Reading"), model.habitList.value.archived.map { it.name })
        habits.failArchive = true
        model.refreshHabits()
        assertEquals("Reading", model.habitList.value.archived.single().name)
        assertFalse(model.habitList.value.loading)
    }

    private class FakeSquads : SquadRepository {
        private var team = SquadInfo("s1", "Demo", "Testing", "private", 5, 2, 1, false, false, "Member")
        var joins = 0
        var creations = 0
        var full = false
        var failOnce = false
        val joinIds = mutableListOf<UUID>()
        override suspend fun squads(token: String, page: Int) = SquadPage()
        override suspend fun squad(token: String, id: String) = team
        override suspend fun updateSquad(token: String, changes: SquadInfo) = Unit
        override suspend fun disbandSquad(token: String, id: String, expectedVersion: Int) = Unit
        override suspend fun members(token: String, id: String, page: Int) = SquadMembersPage()
        override suspend fun createSquad(token: String, name: String, description: String,
            visibility: String, memberLimit: Int, requestId: UUID): SquadInfo {
            creations++
            team = SquadInfo("s1", name, description, visibility, memberLimit, 1, 1, true, true, "Leader")
            return team
        }
        override suspend fun currentInvitation(token: String, id: String): SquadInvitation = throw ApiFailure(404)
        override suspend fun previewInvitation(token: String, code: String): SquadInvitationPreview {
            if (code == "hr_expired") throw ApiFailure(410, "invitation_expired")
            return SquadInvitationPreview("s1", "Demo", "Testing", "private", 1, 5, "tomorrow")
        }
        override suspend fun joinSquad(token: String, code: String, requestId: UUID): String {
            joins++
            joinIds += requestId
            if (full) throw ApiFailure(409, "squad_full")
            if (failOnce) { failOnce = false; throw IOException("uncertain") }
            return "s1"
        }
    }

    private class FakeHabits : HabitRepository {
        var deletions = 0
        var failArchive = false
        override suspend fun createHabit(accessToken: String, name: String, requestId: UUID) = Unit
        override suspend fun listHabits(accessToken: String) = listOf(HabitSummary("h2", "Active"))
        override suspend fun archivedHabits(accessToken: String): List<HabitSummary> {
            if (failArchive) throw IOException("read failed")
            return listOf(HabitSummary("h1", "Reading", "Archived"))
        }
        override suspend fun habitDetail(accessToken: String, id: String) = HabitSummary("h1", "Reading", "Archived")
        override suspend fun deleteHabit(accessToken: String, id: String) {
            throw ApiFailure(409, "habit_has_history")
        }
    }
}
