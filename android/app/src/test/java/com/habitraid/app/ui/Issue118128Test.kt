package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test

class Issue118128Test {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val auth = object : AuthRepository, AgentRepository {
        override suspend fun generateAgentDraft(token: String, habitId: String, requestId: UUID,
            goal: String, preferences: String?, preferredMethod: String?): AgentDraft = throw UnsupportedOperationException()
        override suspend fun decideAgentDraft(token: String, draft: AgentDraft, requestId: UUID, confirm: Boolean): String = throw UnsupportedOperationException()
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String) = AuthSession(email, "token")
        override suspend fun currentAccount(accessToken: String) = "member@example.test"
        override suspend fun logout(accessToken: String) = Unit
    }

    @Test fun capacityAndReminderFollowServerAndArchiveCancelsAlarm() {
        val habits = FakeHabits()
        val alarms = FakeAlarms()
        val model = HomeViewModel(auth, scope, habits = habits, planRepository = FakePlans(), reminderScheduler = alarms)
        model.login("member@example.test", "password123")
        model.refreshHabits()
        assertEquals(HabitCapacity(20, 20), model.habitList.value.capacity)
        assertEquals("08:30", alarms.scheduled.single().time)

        model.openHabit(habits.habit)
        assertEquals("08:30", model.habitDetail.value.reminder.time)
        model.saveHabitReminder(HabitReminder(false, "08:30"))
        assertFalse(habits.reminder.enabled)
        assertEquals("h1", alarms.cancelled.last())
        model.saveHabitReminder(HabitReminder(true, "09:00"))
        assertEquals("09:00", alarms.scheduled.single().time)
        model.setHabitArchived(true)
        assertEquals("h1", alarms.cancelled.last())
    }

    @Test fun archivedCardRestoresOrDeletesWithoutOpeningDetails() {
        val habits = FakeHabits().apply { habit = habit.copy(status = "Archived") }
        val model = HomeViewModel(auth, scope, habits = habits, planRepository = FakePlans())
        model.login("member@example.test", "password123")
        model.refreshHabits()
        model.manageArchived(model.habitList.value.archived.single(), delete = false)
        assertTrue(model.habitList.value.message.orEmpty().contains("先归档"))
        assertNull(model.habitDetail.value.habit)
        habits.atLimit = false
        model.manageArchived(model.habitList.value.archived.single(), delete = false)
        assertEquals("h1", model.habitList.value.items.single().id)
        assertTrue(model.habitList.value.archived.isEmpty())
        assertNull(model.habitDetail.value.habit)
        habits.habit = habits.habit.copy(status = "Archived")
        model.refreshHabits()
        model.manageArchived(model.habitList.value.archived.single(), delete = true)
        assertTrue(model.habitList.value.archived.isEmpty())
        assertTrue(model.habitList.value.items.isEmpty())
        assertNull(model.habitDetail.value.habit)
        assertEquals("Deleted", habits.habit.status)
    }

    @Test fun restoreAtCapacityShowsArchiveInstruction() {
        val habits = FakeHabits()
        habits.habit = habits.habit.copy(status = "Archived")
        val model = HomeViewModel(auth, scope, habits = habits)
        model.login("member@example.test", "password123")
        model.openHabit(habits.habit)
        model.setHabitArchived(false)
        assertTrue(model.habitDetail.value.message.orEmpty().contains("先归档"))
    }

    @Test fun transferRefreshesRoleAndPermissionFailureKeepsMemberList() {
        val squads = FakeSquads()
        val model = HomeViewModel(auth, scope, squadRepository = squads)
        model.login("member@example.test", "password123")
        model.loadSquads()
        model.openSquad("s1")
        val other = model.squadPanel.value.members.items.last()
        model.askSquadMemberAction("transfer", other)
        model.confirmSquadMemberAction()
        assertEquals("Member", model.squadPanel.value.selected?.myRole)
        assertEquals("Leader", model.squadPanel.value.members.items.last().role)
        assertNull(model.squadPanel.value.invitation)

        squads.resetLeader()
        squads.failRemove = true
        model.openSquad("s1")
        model.askSquadMemberAction("remove", other)
        model.confirmSquadMemberAction()
        assertEquals("Member", model.squadPanel.value.selected?.myRole)
        assertTrue(model.squadPanel.value.message.orEmpty().contains("权限"))
    }

    @Test fun removeThenLeaveRefreshesServerMembership() {
        val squads = FakeSquads()
        val model = HomeViewModel(auth, scope, squadRepository = squads)
        model.login("member@example.test", "password123")
        model.loadSquads()
        model.openSquad("s1")
        model.askSquadMemberAction("remove", model.squadPanel.value.members.items.last())
        model.confirmSquadMemberAction()
        assertEquals(1, model.squadPanel.value.members.items.size)
        squads.becomeMember()
        model.openSquad("s1")
        model.askSquadMemberAction("leave", model.squadPanel.value.members.items.first())
        model.confirmSquadMemberAction()
        assertNull(model.squadPanel.value.selected)
        assertTrue(model.squadPanel.value.message.orEmpty().contains("退出"))
    }

    private class FakeHabits : HabitRepository {
        var habit = HabitSummary("h1", "读书")
        var reminder = HabitReminder(true, "08:30")
        var atLimit = true
        override suspend fun deleteHabit(accessToken: String, id: String) {
            assertEquals(habit.id, id)
            habit = habit.copy(status = "Deleted")
        }
        override suspend fun createHabit(accessToken: String, name: String, requestId: UUID) = Unit
        override suspend fun listHabits(accessToken: String) = if (habit.status == "Active") listOf(habit) else emptyList()
        override suspend fun archivedHabits(accessToken: String) = if (habit.status == "Archived") listOf(habit) else emptyList()
        override suspend fun habitCapacity(accessToken: String) = HabitCapacity(20, 20)
        override suspend fun habitReminder(accessToken: String, id: String) = reminder
        override suspend fun updateHabitReminder(accessToken: String, id: String, reminder: HabitReminder): HabitReminder {
            this.reminder = reminder
            return reminder
        }
        override suspend fun habitDetail(accessToken: String, id: String) = habit
        override suspend fun setHabitArchived(accessToken: String, id: String, archived: Boolean): HabitSummary {
            if (!archived && atLimit) throw ApiFailure(409, "active_habit_limit_reached")
            habit = habit.copy(status = if (archived) "Archived" else "Active")
            reminder = reminder.copy(enabled = false)
            return habit
        }
    }

    private class FakeAlarms : HabitReminderScheduler {
        var scheduled = emptyList<ScheduledHabitReminder>()
        val cancelled = mutableListOf<String>()
        override fun reconcile(reminders: List<ScheduledHabitReminder>): Boolean { scheduled = reminders; return true }
        override fun upsert(reminder: ScheduledHabitReminder): Boolean { scheduled = listOf(reminder); return true }
        override fun cancel(habitId: String) { cancelled += habitId; scheduled = scheduled.filterNot { it.habitId == habitId } }
        override fun clearAll() { scheduled = emptyList() }
    }

    private class FakePlans : HabitPlanRepository {
        override suspend fun getPlan(token: String, habitId: String) = CheckInPlan(habitId, 1, "count", 3, 1, null, "次")
        override suspend fun savePlan(token: String, habitId: String, plan: CheckInPlan) = plan
        override suspend fun weeklyProgress(token: String, habitId: String) = WeeklyProgress(0, 3, false, false)
        override suspend fun submitCheckIn(token: String, habitId: String, plan: CheckInPlan, count: Int, requestId: UUID): CheckInRecord = throw UnsupportedOperationException()
        override suspend fun startTimer(token: String, habitId: String, plan: CheckInPlan, requestId: UUID): CheckInTimer = throw UnsupportedOperationException()
        override suspend fun currentTimer(token: String, habitId: String): CheckInTimer = throw UnsupportedOperationException()
        override suspend fun changeTimer(token: String, habitId: String, timer: CheckInTimer, action: String): CheckInTimer = throw UnsupportedOperationException()
        override suspend fun submitTimedCheckIn(token: String, habitId: String, plan: CheckInPlan, timer: CheckInTimer, requestId: UUID): CheckInRecord = throw UnsupportedOperationException()
        override suspend fun listCheckIns(token: String, habitId: String, page: Int): List<CheckInRecord> = emptyList()
    }

    private class FakeSquads : SquadRepository {
        var team = SquadInfo("s1", "读书队", "", 5, 2, 1, true, true, "Leader")
        var failRemove = false
        private var members = listOf(SquadMember("me", "Leader", "我", null, true),
            SquadMember("other", "Member", "同伴", null, false))
        fun resetLeader() {
            team = team.copy(myRole = "Leader", canEdit = true, canDisband = true)
            members = listOf(members[0].copy(role = "Leader"), members[1].copy(role = "Member"))
        }
        fun becomeMember() {
            team = team.copy(myRole = "Member", canEdit = false, canDisband = false)
            members = members.map { if (it.isMe) it.copy(role = "Member") else it }
        }
        override suspend fun squads(token: String, page: Int) = SquadPage(listOf(team))
        override suspend fun squad(token: String, id: String) = team
        override suspend fun members(token: String, id: String, page: Int) = SquadMembersPage(members)
        override suspend fun currentInvitation(token: String, id: String): SquadInvitation = throw ApiFailure(404)
        override suspend fun updateSquad(token: String, changes: SquadInfo) = Unit
        override suspend fun disbandSquad(token: String, id: String, expectedVersion: Int) = Unit
        override suspend fun transferSquadLeadership(token: String, id: String, membershipId: String) {
            team = team.copy(myRole = "Member", canEdit = false, canDisband = false)
            members = listOf(members[0].copy(role = "Member"), members[1].copy(role = "Leader"))
        }
        override suspend fun removeSquadMember(token: String, id: String, membershipId: String) {
            if (failRemove) { team = team.copy(myRole = "Member"); throw ApiFailure(403, "leader_required") }
            members = members.filterNot { it.membershipId == membershipId }
        }
        override suspend fun leaveSquad(token: String, id: String, membershipId: String) {
            members = members.filterNot { it.membershipId == membershipId }
        }
    }
}
