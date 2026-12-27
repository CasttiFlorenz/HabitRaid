package com.habitraid.app.ui

import com.habitraid.app.data.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class Issue354SessionTest {
    private class Plans : HabitPlanRepository {
        override suspend fun getPlan(token: String, habitId: String) = CheckInPlan(habitId, 2, "review", null, null, null, "次", 10)
        override suspend fun savePlan(token: String, habitId: String, plan: CheckInPlan) = plan
        override suspend fun weeklyProgress(token: String, habitId: String) = WeeklyProgress(0, null, false, false,
            targetCount = 10, achievedCount = 2, unit = "次")
        override suspend fun actionPointBalance(token: String) = 17L
        override suspend fun submitCheckIn(token: String, habitId: String, plan: CheckInPlan, count: Int, requestId: UUID): CheckInRecord = error("not used")
        override suspend fun startTimer(token: String, habitId: String, plan: CheckInPlan, requestId: UUID): CheckInTimer = error("not used")
        override suspend fun currentTimer(token: String, habitId: String): CheckInTimer = error("not used")
        override suspend fun changeTimer(token: String, habitId: String, timer: CheckInTimer, action: String): CheckInTimer = error("not used")
        override suspend fun submitTimedCheckIn(token: String, habitId: String, plan: CheckInPlan, timer: CheckInTimer, requestId: UUID): CheckInRecord = error("not used")
        override suspend fun listCheckIns(token: String, habitId: String, page: Int) = emptyList<CheckInRecord>()
    }
    private class Backend : AuthRepository, ReviewSubmissionRepository, SquadRepository {
        var uploads = 0
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String) = AuthSession(email, email)
        override suspend fun currentAccount(accessToken: String) = accessToken
        override suspend fun logout(accessToken: String) = Unit
        override suspend fun uploadEvidence(token: String, image: EvidenceImage): UploadedEvidence {
            uploads++
            return UploadedEvidence("image", "2099-01-01T00:00:00Z")
        }
        override suspend fun submitReview(token: String, habitId: String, input: ReviewSubmissionInput) =
            ReviewSubmissionReceipt("pending", "Pending", 1) // The client must never apply a submission credit.
        override suspend fun squads(token: String, page: Int) = SquadPage(listOf(SquadInfo("s", "队伍", "", 5, 2, 1, false, false)))
        override suspend fun squad(token: String, id: String) = squads(token, 1).items.single()
        override suspend fun updateSquad(token: String, changes: SquadInfo) = Unit
        override suspend fun disbandSquad(token: String, id: String, expectedVersion: Int) = Unit
        override suspend fun members(token: String, id: String, page: Int) = SquadMembersPage(listOf(SquadMember("m", "Member", "队友", null, false)))
    }
    private fun model(backend: Backend, source: EvidenceImageSource): HomeViewModel {
        val habits = object : HabitRepository {
            override suspend fun createHabit(accessToken: String, name: String, requestId: UUID) = Unit
            override suspend fun listHabits(accessToken: String) = listOf(HabitSummary("h", "练习"))
        }
        return HomeViewModel(backend, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), habits = habits,
            planRepository = Plans(), evidenceImages = source).also {
            it.login("one@example.test", "password123"); it.refreshHabits(); it.openHabit(HabitSummary("h", "练习"))
            it.reviews.addImages(listOf("content://one"), it.reviews.ticket())
            it.reviews.reviewer("m", true)
            assertTrue(it.reviews.state.value.valid)
        }
    }

    @Test fun pendingReceiptReturnsHomeWithoutChangingPointsOrProgress() {
        val backend = Backend()
        val model = model(backend, object : EvidenceImageSource {
            override suspend fun read(uri: String) = EvidenceImage(byteArrayOf(1), "image/png")
        })
        assertEquals(17L, model.habitList.value.actionPointBalance)
        model.reviews.send()
        assertEquals("Pending", model.reviews.state.value.receipt!!.status)
        assertEquals(17L, model.habitList.value.actionPointBalance)
        assertNull(model.habitDetail.value.habit)
        assertEquals(2, model.habitList.value.cards.getValue("h").progress!!.achieved)
        model.openHabit(HabitSummary("h", "练习"))
        assertNull(model.reviews.state.value.receipt)
        assertTrue(model.reviews.state.value.images.isEmpty())
        assertEquals(17L, model.habitDetail.value.actionPointBalance)
        assertEquals(2, model.habitDetail.value.progress!!.achieved)
        assertNull(model.habitDetail.value.successfulCheckIn)
    }

    @Test fun imageReadFinishingAfterAccountChangeCannotUploadUnderNewToken() {
        val backend = Backend(); val read = CompletableDeferred<Unit>()
        val model = model(backend, object : EvidenceImageSource {
            override suspend fun read(uri: String): EvidenceImage {
                withContext(NonCancellable) { read.await() }
                return EvidenceImage(byteArrayOf(1), "image/png")
            }
        })
        model.reviews.send(); assertTrue(model.reviews.state.value.working)
        model.signOut(); model.login("two@example.test", "password123")
        read.complete(Unit)
        assertEquals(0, backend.uploads)
        assertEquals("two@example.test", model.state.value.email)
        assertNull(model.reviews.state.value.owner)
        assertTrue(model.reviews.state.value.images.isEmpty())
    }
}
