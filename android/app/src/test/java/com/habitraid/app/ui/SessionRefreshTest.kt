package com.habitraid.app.ui

import com.habitraid.app.data.ApiFailure
import com.habitraid.app.data.AuthRepository
import com.habitraid.app.data.AuthSession
import com.habitraid.app.data.HabitRepository
import com.habitraid.app.data.HabitSummary
import com.habitraid.app.data.SessionStore
import com.habitraid.app.data.StoredSession
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionRefreshTest {
    @Test fun concurrentUnauthorizedRequestsShareOneRefreshAndRetryWithRotatedToken() = runBlocking {
        val auth = FakeAuth()
        val habits = FakeHabits().apply { blockInitialRequests = true }
        val model = model(auth, habits)
        model.login("a@example.com", "password123")

        model.refreshHabits()
        model.refreshHabits()
        habits.initialRequests.await()
        habits.releaseInitialRequests.complete(Unit)

        assertEquals(1, auth.refreshCalls)
        assertEquals(listOf("access-a", "access-a", "access-b", "access-b"), habits.tokens)
        assertEquals("a@example.com", model.state.value.email)
    }

    @Test fun rejectedRefreshClearsActiveSessionAndStoredCredentials() {
        val store = FakeStore(StoredSession(AuthSession("a@example.com", "access-a", "refresh-a")))
        val auth = FakeAuth().apply { refreshError = ApiFailure(401) }
        val model = HomeViewModel(
            auth,
            CoroutineScope(Dispatchers.Unconfined),
            FakeHabits().apply { alwaysUnauthorized = true },
            store
        )
        model.login("a@example.com", "password123")
        model.refreshHabits()

        assertNull(model.state.value.email)
        assertNull(store.value)
    }

    @Test fun networkFailureDuringRefreshKeepsSessionForRetry() {
        val store = FakeStore()
        val auth = FakeAuth().apply { refreshError = IOException("offline") }
        val model = HomeViewModel(
            auth,
            CoroutineScope(Dispatchers.Unconfined),
            FakeHabits().apply { alwaysUnauthorized = true },
            store
        )
        model.login("a@example.com", "password123")
        model.refreshHabits()

        assertEquals("a@example.com", model.state.value.email)
        assertEquals(1, auth.refreshCalls)
        assertEquals(1, store.value?.pendingRefreshId?.let { 1 } ?: 0)
    }

    private fun model(auth: AuthRepository, habits: HabitRepository) =
        HomeViewModel(auth, CoroutineScope(Dispatchers.Unconfined), habits)

    private class FakeStore(var value: StoredSession? = null) : SessionStore {
        override fun read() = value
        override fun write(value: StoredSession) { this.value = value }
        override fun clear(): Boolean { value = null; return true }
    }

    private class FakeAuth : AuthRepository {
        var refreshCalls = 0
        var refreshError: Exception? = null
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String) =
            AuthSession(email, "access-a", "refresh-a")
        override suspend fun currentAccount(accessToken: String) = "a@example.com"
        override suspend fun logout(accessToken: String) = Unit
        override suspend fun refresh(email: String, refreshToken: String, requestId: UUID): AuthSession {
            refreshCalls++
            refreshError?.let { throw it }
            return AuthSession(email, "access-b", "refresh-b")
        }
    }

    private class FakeHabits : HabitRepository {
        val tokens = mutableListOf<String>()
        var alwaysUnauthorized = false
        var blockInitialRequests = false
        val initialRequests = CompletableDeferred<Unit>()
        val releaseInitialRequests = CompletableDeferred<Unit>()
        private var initialCount = 0

        override suspend fun listHabits(accessToken: String): List<HabitSummary> {
            tokens += accessToken
            if (accessToken == "access-a") {
                initialCount++
                if (blockInitialRequests && initialCount == 2) initialRequests.complete(Unit)
                if (blockInitialRequests) releaseInitialRequests.await()
                throw ApiFailure(401)
            }
            if (alwaysUnauthorized) throw ApiFailure(401)
            return listOf(HabitSummary("h1", "reading"))
        }

        override suspend fun createHabit(accessToken: String, name: String, requestId: UUID) = Unit
    }
}
