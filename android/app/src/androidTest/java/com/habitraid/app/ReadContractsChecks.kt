package com.habitraid.app

import android.content.Context
import com.habitraid.app.data.*
import com.habitraid.app.ui.HomeViewModel
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject

/** #129: real Retrofit reads and fresh page models against a disposable API. */
internal class ReadContractsChecks(
    private val context: Context,
    private val server: ServerRepository,
    private val fixture: JSONObject,
    private val output: StringBuilder
) {
    private fun passed(name: String) { output.append("PASS $name\n") }
    private suspend fun failure(status: Int, action: suspend () -> Unit) {
        try { action(); error("Expected HTTP $status") }
        catch (error: ApiFailure) { check(error.status == status) }
    }

    suspend fun run() = withTimeout(120_000) {
        val store = KeystoreSessionStore(context)
        val email = fixture.getString("email")
        val habitId = fixture.getString("habitId")
        if (fixture.getString("phase") == "save") {
            val session = server.login(email, "ValidPass123")
            store.write(StoredSession(session))
            server.updateProfile(session.accessToken, "Read129", null, "Asia/Shanghai")
            server.updateHabitReminder(session.accessToken, habitId, HabitReminder(true, "08:30"))
            server.requestAccountDeletion(session.accessToken, "ValidPass123")
            passed("android-save-profile-reminder-deletion-and-persist-session")
            return@withTimeout
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            // No page state survives from the save instrumentation process.
            val model = HomeViewModel(server, scope, habits = server, sessionStore = store,
                squadRepository = server, planRepository = server)
            model.restoreSession()
            check(model.state.first { !it.restoring }.email == email)
            val token = checkNotNull(store.read()).session.accessToken
            model.refreshProfile()
            val profile = checkNotNull(model.state.first { !it.busy }.showcase)
            check(profile.nickname == "Read129" && profile.timeZone == "Asia/Shanghai")
            check(profile.level >= 1 && profile.frame.resource.isNotBlank())
            model.loadDeletionStatus()
            val deletion = model.state.first { !it.busy }.deletionStatus
            check(deletion?.status == "pending" && deletion.deadlineUtc != null && deletion.canCancel)
            passed("cold-profile-decorations-and-deletion-deadline")

            model.refreshHabits()
            val list = model.habitList.first { !it.loading }
            check(list.items.size == 2 && list.archived.single().id == fixture.getString("archivedId"))
            check(list.capacity == HabitCapacity(2, 20))
            model.openHabit(list.items.first { it.id == habitId })
            var detail = model.habitDetail.first { !it.busy }
            check(detail.reminder == HabitReminder(true, "08:30"))
            check(detail.habit?.currentPlan?.version == 3 && detail.plan?.version == 3)
            check(detail.progress?.start != null && detail.progress?.endExclusive != null)
            check(detail.progress?.planVersion == 3 && detail.progress?.todayAchieved == true)
            check(detail.agentDraft?.id == fixture.getString("draftId"))
            check(detail.agentDraft?.status == "PendingConfirmation")
            check(server.agentDraft(token, fixture.getString("draftId")).status == "PendingConfirmation")
            passed("cold-habit-lists-capacity-reminder-plan-week-and-pending-draft")

            model.loadHistory()
            detail = model.habitDetail.first { !it.busy }
            check(detail.history.size == 20 && detail.historyHasMore)
            check(detail.ledger?.items?.size == 20 && detail.ledger?.hasMore == true)
            model.loadHistory(2)
            detail = model.habitDetail.first { !it.busy }
            check(detail.history.size == 21 && !detail.historyHasMore)
            model.loadMoreLedger()
            detail = model.habitDetail.first { !it.busy }
            check(detail.ledger?.items?.size == 21 && detail.ledger?.hasMore == false)
            check(detail.history.map { it.id }.distinct().size == 21)
            check(detail.ledger!!.items.map { it.id }.distinct().size == 21)
            check(detail.history.all { it.plan?.version == 2 && it.plan?.targetCount == 10 })
            check(detail.actionPointBalance == fixture.getLong("balance"))
            val record = server.checkInDetail(token, fixture.getString("recordId"))
            check(record.plan?.version == 2 && record.plan?.targetCount == 10)
            check(server.listCheckInsPage(token, habitId, 3).items.isEmpty())
            check(server.actionPointLedger(token, 3).items.isEmpty())
            passed("history-detail-original-plan-balance-ledger-pagination-and-last-page")

            model.closeHabit()
            model.openHabit(list.items.first { it.id == fixture.getString("timedId") })
            detail = model.habitDetail.first { !it.busy }
            check(detail.timer?.status == "Paused" && detail.timer!!.elapsedSeconds >= 61)
            check(detail.agentDraft == null)
            model.loadHistory()
            check(model.habitDetail.first { !it.busy }.history.isEmpty())
            passed("cold-timer-state-and-accumulated-seconds-without-draft")

            model.loadSquads()
            val panel = model.squadPanel.first { !it.busy }
            check(panel.page.items.single().id == fixture.getString("squadId"))
            model.openSquad(fixture.getString("squadId"))
            val squad = model.squadPanel.first { !it.busy }
            check(squad.selected?.myRole == "Leader" && squad.selected?.canEdit == true)
            check(squad.selected?.canDisband == true && squad.members.items.size == 2)
            check(squad.members.items.count { it.isMe } == 1)
            check(squad.invitation?.status == "active" && squad.invitation?.code != null)
            check(server.squads(token, 2).items.isEmpty())
            check(server.members(token, fixture.getString("squadId"), 2).items.isEmpty())
            passed("cold-squad-permissions-members-current-invitation-and-empty-last-pages")

            val other = server.login(fixture.getString("otherEmail"), "ValidPass123").accessToken
            check(server.profileShowcase(other).email != email)
            check(server.accountDeletionStatus(other).status == "none")
            check(server.listHabits(other).isEmpty() && server.archivedHabits(other).isEmpty())
            check(server.habitCapacity(other) == HabitCapacity(0, 20))
            check(server.actionPointBalance(other) == 0L && server.actionPointLedger(other).items.isEmpty())
            check(server.squads(other, 1).items.isEmpty())
            val preview = server.previewInvitation(other, fixture.getString("inviteCode"))
            check(preview.squadId == fixture.getString("squadId") && preview.memberCount == 2)
            val member = server.login(fixture.getString("memberEmail"), "ValidPass123").accessToken
            check(!server.squad(member, fixture.getString("squadId")).canEdit)
            failure(403) { server.currentInvitation(member, fixture.getString("squadId")) }
            passed("empty-account-isolation-and-holder-preview-with-member-permission")

            for (id in listOf(habitId, UUID.randomUUID().toString())) {
                failure(404) { server.habitDetail(other, id) }
                failure(404) { server.getPlan(other, id) }
                failure(404) { server.habitReminder(other, id) }
                failure(404) { server.weeklyProgress(other, id) }
                failure(404) { server.currentTimer(other, id) }
                check(server.pendingAgentDraft(other, id) == null)
                failure(404) { server.listCheckInsPage(other, id) }
            }
            for (id in listOf(fixture.getString("recordId"), UUID.randomUUID().toString()))
                failure(404) { server.checkInDetail(other, id) }
            for (id in listOf(fixture.getString("draftId"), UUID.randomUUID().toString()))
                failure(404) { server.agentDraft(other, id) }
            for (id in listOf(fixture.getString("squadId"), UUID.randomUUID().toString())) {
                failure(404) { server.squad(other, id) }
                failure(404) { server.members(other, id) }
                failure(404) { server.currentInvitation(other, id) }
            }
            failure(400) { server.actionPointLedger(token, 0) }
            failure(401) { server.actionPointLedger("invalid") }
            passed("missing-and-cross-account-details-404-pagination-400-session-401")
        } finally { scope.cancel() }
    }
}
