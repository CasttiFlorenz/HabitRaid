package com.habitraid.app.ui

import com.habitraid.app.data.AuthRepository
import com.habitraid.app.data.AuthSession
import com.habitraid.app.data.ApiFailure
import com.habitraid.app.data.HabitRepository
import com.habitraid.app.data.HabitSummary
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HabitListTest {
    @Test fun refreshingReplacesListRatherThanDuplicatingIt() {
        val habits = FakeHabits()
        val model = model(habits)
        habits.results += CompletableDeferred(listOf(HabitSummary("1", "每天读书")))
        model.refreshHabits()
        habits.results += CompletableDeferred(listOf(HabitSummary("1", "每天读书")))
        model.refreshHabits()

        assertEquals(2, habits.calls)
        assertEquals(listOf("每天读书"), model.habitList.value.items.map { it.name })
        assertFalse(model.habitList.value.loading)
    }

    @Test fun earlierResponseCannotReplaceLatestRefresh() {
        val habits = FakeHabits()
        val model = model(habits)
        val earlier = CompletableDeferred<List<HabitSummary>>()
        val latest = CompletableDeferred<List<HabitSummary>>()
        habits.results += earlier
        habits.results += latest
        model.refreshHabits()
        model.refreshHabits()

        latest.complete(listOf(HabitSummary("2", "新习惯")))
        earlier.complete(listOf(HabitSummary("1", "旧列表")))

        assertEquals(listOf("新习惯"), model.habitList.value.items.map { it.name })
    }

    @Test fun expiredListSessionClearsAccountAndHabitState() {
        val habits = FakeHabits()
        val model = model(habits)
        habits.failure = ApiFailure(401)

        model.refreshHabits()

        assertEquals(null, model.state.value.email)
        assertEquals("登录已失效，请重新登录", model.state.value.message)
        assertEquals(emptyList<HabitSummary>(), model.habitList.value.items)
        model.refreshHabits()
        assertEquals(1, habits.calls)
    }

    @Test fun delayedAccountAResponseCannotOverwriteAccountBList() {
        val habits = FakeHabits()
        val model = model(habits)
        val accountA = CompletableDeferred<List<HabitSummary>>()
        val accountB = CompletableDeferred<List<HabitSummary>>()
        habits.results += accountA
        model.refreshHabits()

        model.signOut()
        assertEquals(null, model.state.value.email)
        model.login("b@example.com", "password123")
        assertEquals(emptyList<HabitSummary>(), model.habitList.value.items)
        habits.results += accountB
        model.refreshHabits()

        accountB.complete(listOf(HabitSummary("b-1", "B 的习惯")))
        assertEquals("b@example.com", model.state.value.email)
        assertEquals(listOf("B 的习惯"), model.habitList.value.items.map { it.name })
        accountA.complete(listOf(HabitSummary("a-1", "A 的习惯")))

        assertEquals(listOf("token-a", "token-b"), habits.tokens)
        assertEquals(listOf("B 的习惯"), model.habitList.value.items.map { it.name })
        assertFalse(model.habitList.value.loading)
        assertTrue(model.habitList.value.message == null)
    }

    private fun model(habits: HabitRepository) =
        HomeViewModel(FakeAuth(), CoroutineScope(Dispatchers.Unconfined), habits).also {
            it.login("a@example.com", "password123")
        }

    private class FakeAuth : AuthRepository {
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String) =
            AuthSession(email, "token-${email.substringBefore('@')}")
        override suspend fun currentAccount(accessToken: String) = "a@example.com"
        override suspend fun logout(accessToken: String) = Unit
    }

    private class FakeHabits : HabitRepository {
        val results = ArrayDeque<CompletableDeferred<List<HabitSummary>>>()
        var calls = 0
        val tokens = mutableListOf<String>()
        var failure: ApiFailure? = null
        override suspend fun createHabit(accessToken: String, name: String, requestId: UUID) = Unit
        override suspend fun listHabits(accessToken: String): List<HabitSummary> {
            calls++
            tokens += accessToken
            failure?.let { throw it }
            return results.removeFirst().await()
        }
    }
}
