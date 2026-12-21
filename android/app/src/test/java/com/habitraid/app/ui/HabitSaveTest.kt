package com.habitraid.app.ui

import com.habitraid.app.data.AuthRepository
import com.habitraid.app.data.AuthSession
import com.habitraid.app.data.ApiFailure
import com.habitraid.app.data.HabitRepository
import com.habitraid.app.data.HabitSummary
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HabitSaveTest {
    @Test fun rapidSaveClicksSendOneRequest() {
        val habits = FakeHabits()
        habits.pending = CompletableDeferred()
        val model = model(habits)
        model.updateHabitName(" reading ")
        model.previewHabit()

        model.saveHabit()
        model.saveHabit()

        assertEquals(1, habits.calls.size)
        assertEquals("reading", habits.calls.single().second)
        assertTrue(model.habitForm.value.saving)
        habits.pending!!.complete(Unit)
        assertTrue(model.habitForm.value.saved)
        org.junit.Assert.assertNull(model.state.value.message)
    }

    @Test fun failureKeepsInputAndRetryUsesSameRequestId() {
        val habits = FakeHabits().apply { failure = IOException("offline") }
        val model = model(habits)
        model.updateHabitName(" reading ")
        model.previewHabit()

        model.saveHabit()
        assertEquals(" reading ", model.habitForm.value.name)
        assertEquals("reading", model.habitForm.value.previewName)
        assertEquals("无法连接服务，请重试", model.habitForm.value.message)
        assertFalse(model.habitForm.value.saving)

        habits.failure = null
        model.saveHabit()
        assertEquals(2, habits.calls.size)
        assertEquals(habits.calls[0].third, habits.calls[1].third)
        assertTrue(model.habitForm.value.saved)

        model.clearHabitForm()
        model.updateHabitName("running")
        model.previewHabit()
        model.saveHabit()
        assertNotEquals(habits.calls[1].third, habits.calls[2].third)
    }

    @Test fun expiredSaveSessionReturnsToLoginAndClearsForm() {
        val habits = FakeHabits().apply { apiFailure = ApiFailure(401) }
        val model = model(habits)
        model.updateHabitName("每天读书")
        model.previewHabit()

        model.saveHabit()

        assertEquals(null, model.state.value.email)
        assertEquals("登录已失效，请重新登录", model.state.value.message)
        assertEquals("", model.habitForm.value.name)
        assertFalse(model.habitForm.value.saving)
    }

    private fun model(habits: HabitRepository): HomeViewModel =
        HomeViewModel(FakeAuth(), CoroutineScope(Dispatchers.Unconfined), habits).also {
            it.login("a@example.com", "password123")
        }

    private class FakeAuth : AuthRepository {
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String) = AuthSession(email, "test-token")
        override suspend fun currentAccount(accessToken: String) = "a@example.com"
        override suspend fun logout(accessToken: String) = Unit
    }

    private class FakeHabits : HabitRepository {
        val calls = mutableListOf<Triple<String, String, UUID>>()
        var failure: IOException? = null
        var apiFailure: ApiFailure? = null
        var pending: CompletableDeferred<Unit>? = null
        override suspend fun createHabit(accessToken: String, name: String, requestId: UUID) {
            calls += Triple(accessToken, name, requestId)
            pending?.await()
            apiFailure?.let { throw it }
            failure?.let { throw it }
        }
        override suspend fun listHabits(accessToken: String): List<HabitSummary> = emptyList()
    }
}
