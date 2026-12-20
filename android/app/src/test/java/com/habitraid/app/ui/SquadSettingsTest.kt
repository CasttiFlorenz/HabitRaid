package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test

class SquadSettingsTest {
    private val team = SquadInfo("s1", "Read", "Daily", 5, 3, 1, true, true)
    private val repo = FakeRepository(team)
    private val model = HomeViewModel(repo, CoroutineScope(Dispatchers.Unconfined)).apply {
        login("alice@example.test", "password123")
        loadSquads()
    }

    @Test fun disbandUsesSelectedPermissionsAndVersionInsteadOfStaleList() {
        val panel = SquadPanelState(page = SquadPage(listOf(team)),
            selected = team.copy(version = 9, myRole = "Leader"))
        assertEquals(9, panel.disbandTarget(team.id)?.version)
        assertNull(panel.copy(selected = team.copy(myRole = "Member", canDisband = false))
            .disbandTarget(team.id))
        assertNull(panel.disbandTarget(null))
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

    @Test fun disbandRefillsFirstPageAndClearsHasMore() {
        repo.extraTeams = (2..21).map { team.copy(id = "s$it") }
        model.loadSquads()
        assertTrue(model.squadPanel.value.page.hasMore)
        model.askDisband(team.id)
        model.confirmDisband()
        repo.release.complete(Unit)
        assertEquals(SquadPage(repo.extraTeams, page = 1, hasMore = false), model.squadPanel.value.page)
        assertEquals(repo.extraTeams.associate { it.id to "Captain ${it.id}" }, model.squadPanel.value.leaderNames)
    }

    @Test fun disbandLastItemOnSecondPageReturnsToFirstPage() {
        repo.extraTeams = (2..21).map { team.copy(id = "s$it") }
        model.loadSquads(2)
        model.askDisband("s21")
        model.confirmDisband()
        repo.release.complete(Unit)
        val page = model.squadPanel.value.page
        assertEquals(1, page.page)
        assertEquals((1..20).map { "s$it" }, page.items.map { it.id })
        assertFalse(page.hasMore)
    }

    @Test fun refreshFailureDoesNotUndoDisbandOrOfferItAgain() {
        model.askDisband(team.id)
        model.confirmDisband()
        repo.failPageRead = true
        repo.release.complete(Unit)
        val panel = model.squadPanel.value
        assertTrue(panel.message.orEmpty().contains("已解散"))
        assertTrue(panel.message.orEmpty().contains("请刷新"))
        assertTrue(panel.page.items.isEmpty())
        assertFalse(panel.busy)
        repo.failPageRead = false
        model.loadSquads()
        assertEquals(1, repo.disbands)
        assertTrue(model.squadPanel.value.page.items.isEmpty())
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
        assertEquals(1, repo.pageReads)
    }

    private class FakeRepository(var team: SquadInfo) : AuthRepository, SquadRepository {
        var updates = 0
        var reads = 0
        var disbands = 0
        var pageReads = 0
        var extraTeams = emptyList<SquadInfo>()
        var failPageRead = false
        private var disbandedId: String? = null
        val release = CompletableDeferred<Unit>()
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String) = AuthSession(email, email)
        override suspend fun currentAccount(accessToken: String) = accessToken
        override suspend fun logout(accessToken: String) = Unit
        override suspend fun members(token: String, id: String, page: Int) =
            SquadMembersPage(listOf(SquadMember("lead-$id", "Leader", "Captain $id", null, true)))
        override suspend fun squads(token: String, page: Int): SquadPage {
            pageReads++
            if (failPageRead) throw IOException()
            val remaining = (listOf(team) + extraTeams).filterNot { it.id == disbandedId }.drop((page - 1) * 20)
            return SquadPage(remaining.take(20), page, remaining.size > 20)
        }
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
            disbandedId = id
        }
    }
}
