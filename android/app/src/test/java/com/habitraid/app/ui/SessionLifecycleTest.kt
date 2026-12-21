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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionLifecycleTest {
    @Test fun logoutInvalidatesRefreshResponseAlreadyInFlight() {
        val store = FakeStore()
        val auth = FakeAuth().apply { refreshGate = CompletableDeferred() }
        val habits = FakeHabits()
        val model = HomeViewModel(auth, CoroutineScope(Dispatchers.Unconfined), habits, store)
        model.login("a@example.com", "password123")

        habits.unauthorized = true
        model.refreshHabits()
        model.signOut()
        auth.refreshGate!!.complete(Unit)

        assertNull(model.state.value.email)
        assertNull(store.value)
        assertEquals(1, auth.logoutCalls)
    }

    @Test fun logoutNetworkFailureKeepsSessionAndRetryCanFinishLogout() {
        val auth = FakeAuth().apply { logoutError = IOException("offline") }
        val model = HomeViewModel(auth, CoroutineScope(Dispatchers.Unconfined), FakeHabits())
        model.login("a@example.com", "password123")

        model.signOut()
        assertEquals("a@example.com", model.state.value.email)
        assertEquals("无法确认退出，请检查网络后重试", model.state.value.message)

        auth.logoutError = null
        model.signOut()
        assertNull(model.state.value.email)
        org.junit.Assert.assertNull(model.state.value.message)
    }

    private class FakeStore(var value: StoredSession? = null) : SessionStore {
        override fun read() = value
        override fun write(value: StoredSession) { this.value = value }
        override fun clear(): Boolean { value = null; return true }
    }

    private class FakeAuth : AuthRepository {
        var refreshGate: CompletableDeferred<Unit>? = null
        var logoutError: Exception? = null
        var logoutCalls = 0
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String) =
            AuthSession(email, "access-a", "refresh-a")
        override suspend fun currentAccount(accessToken: String) = "a@example.com"
        override suspend fun logout(accessToken: String) {
            logoutCalls++
            logoutError?.let { throw it }
        }
        override suspend fun refresh(email: String, refreshToken: String, requestId: UUID): AuthSession {
            refreshGate?.await()
            return AuthSession(email, "access-b", "refresh-b")
        }
    }

    private class FakeHabits : HabitRepository {
        var unauthorized = false
        override suspend fun listHabits(accessToken: String): List<HabitSummary> {
            if (unauthorized) throw ApiFailure(401)
            return emptyList()
        }
        override suspend fun createHabit(accessToken: String, name: String, requestId: UUID) = Unit
    }
}
