package com.habitraid.app.ui

import com.habitraid.app.data.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test

class SquadSettingsTest {
    private val team = SquadInfo("s1", "Read", "Daily", "private", 5, 3, 1, true, true)
    private val repo = FakeRepository(team)
    private val model = HomeViewModel(repo, CoroutineScope(Dispatchers.Unconfined)).apply {
        login("alice@example.test", "password123")
        loadSquads()
    }

    @Test fun editUsesLatestServerResponseAndRejectsInvalidCapacity() {
        model.saveSquad(team.copy(memberLimit = 2))
        assertEquals(0, repo.updates)
        model.saveSquad(team.copy(name = " Read Together ", memberLimit = 3))
        val reloaded = model.squadPanel.value.page.items.single()
        assertEquals("Read Together", reloaded.name)
        assertEquals(2, reloaded.version)
        assertEquals(1, repo.reads)
        model.saveSquad(team.copy(name = "Stale edit"))
        assertEquals(1, repo.updates)
    }

    @Test fun disbandRequiresConfirmationAndDuplicateClicksDoNotReplay() {
        model.confirmDisband()
        model.askDisband(team.id)
        model.askDisband(null)
        model.confirmDisband()
        assertEquals(0, repo.disbands)
        model.askDisband(team.id)
        model.confirmDisband()
        model.confirmDisband()
        assertEquals(1, repo.disbands)
        assertTrue(model.squadPanel.value.page.items.isNotEmpty())
        repo.release.complete(Unit)
        assertTrue(model.squadPanel.value.page.items.isEmpty())
        assertFalse(model.squadPanel.value.busy)
    }

    @Test fun permissionLossClearsOldControlsAndMemberCannotWrite() {
        repo.team = team.copy(canEdit = false, canDisband = false)
        model.saveSquad(team.copy(name = "Edited"))
        assertTrue(model.squadPanel.value.page.items.isEmpty())
        model.loadSquads()
        model.askDisband(team.id)
        assertNull(model.squadPanel.value.confirmId)
        model.saveSquad(team.copy(name = "Second attempt"))
        assertEquals(1, repo.updates)
    }

    @Test fun lateResultCannotReopenFormerAccountsPanel() {
        model.askDisband(team.id)
        model.confirmDisband()
        model.signOut()
        model.login("bob@example.test", "password123")
        repo.release.complete(Unit)
        assertEquals(SquadPanelState(), model.squadPanel.value)
    }

    private class FakeRepository(var team: SquadInfo) : AuthRepository, SquadRepository {
        var updates = 0
        var reads = 0
        var disbands = 0
        val release = CompletableDeferred<Unit>()
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String) = AuthSession(email, email)
        override suspend fun currentAccount(accessToken: String) = accessToken
        override suspend fun logout(accessToken: String) = Unit
        override suspend fun squads(token: String, page: Int) = SquadPage(listOf(team))
        override suspend fun squad(token: String, id: String): SquadInfo {
            reads++
            return team
        }
        override suspend fun updateSquad(token: String, changes: SquadInfo) {
            updates++
            if (!team.canEdit) throw ApiFailure(403)
            team = changes.copy(name = changes.name.trim(), version = team.version + 1)
        }
        override suspend fun disbandSquad(token: String, id: String, expectedVersion: Int) {
            assertEquals(team.version, expectedVersion)
            disbands++
            release.await()
        }
    }
}
