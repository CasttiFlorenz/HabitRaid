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
        assertEquals("已退出登录", model.state.value.message)
    }

    @Test fun expiredAccessRefreshesBeforeLogoutAndOfflineRetryUsesRotatedToken() {
        var now = 0L
        val auth = FakeAuth().apply { expires = 100_000L; logoutError = IOException("offline") }
        val store = FakeStore()
        val model = HomeViewModel(auth, CoroutineScope(Dispatchers.Unconfined), FakeHabits(), store, { now })
        model.login("a@example.com", "password123")
        now = 100_001L
        model.signOut()
        assertEquals("access-b", auth.lastLogout)
        assertEquals("refresh-b", store.value?.session?.refreshToken)
        auth.logoutError = null
        model.signOut()
        assertEquals(1, auth.refreshCalls)
        assertEquals(2, auth.logoutCalls)
        assertNull(store.value)
        assertNull(model.state.value.email)
    }

    @Test fun unexpectedUnauthorizedRequiresRefreshBeforeReportingLogout() {
        val auth = FakeAuth().apply { logoutError = ApiFailure(401) }
        val model = HomeViewModel(auth, CoroutineScope(Dispatchers.Unconfined), FakeHabits(), FakeStore(), { 0L })
        model.login("a@example.com", "password123")
        model.signOut()
        assertEquals(1, auth.refreshCalls)
        assertEquals("access-b", auth.lastLogout)
        assertEquals("退出未完成，请重试", model.state.value.message)
    }

    @Test fun invalidRefreshEndsLocalSessionWithoutAnotherLogout() {
        val auth = FakeAuth().apply {
            logoutError = ApiFailure(401)
            refreshError = ApiFailure(401)
        }
        val store = FakeStore()
        val model = HomeViewModel(auth, CoroutineScope(Dispatchers.Unconfined), FakeHabits(), store)
        model.login("a@example.com", "password123")
        model.signOut()
        assertEquals(1, auth.logoutCalls)
        assertEquals(1, auth.refreshCalls)
        assertNull(store.value)
        assertNull(model.state.value.email)
    }

    @Test fun localClearFailureStillHidesPrivateStateAndWarns() {
        val store = FakeStore().apply { failClear = true }
        val model = HomeViewModel(FakeAuth(), CoroutineScope(Dispatchers.Unconfined), FakeHabits(), store, { 0L })
        model.login("a@example.com", "password123")
        model.signOut()
        assertNull(model.state.value.email)
        assertEquals("本机登录凭据清除失败，请清除应用数据", model.state.value.message)
    }

    private class FakeStore(var value: StoredSession? = null) : SessionStore {
        override fun read() = value
        override fun write(value: StoredSession) { this.value = value }
        var failClear = false
        override fun clear() { check(!failClear); value = null }
    }

    private class FakeAuth : AuthRepository {
        var refreshGate: CompletableDeferred<Unit>? = null
        var logoutError: Exception? = null
        var logoutCalls = 0
        var refreshError: Exception? = null
        var refreshCalls = 0
        var lastLogout = ""
        var expires = Long.MAX_VALUE
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String) =
            AuthSession(email, "access-a", "refresh-a", expires)
        override suspend fun currentAccount(accessToken: String) = "a@example.com"
        override suspend fun logout(accessToken: String) {
            lastLogout = accessToken
            logoutCalls++
            logoutError?.let { throw it }
        }
        override suspend fun refresh(email: String, refreshToken: String, requestId: UUID): AuthSession {
            refreshCalls++
            refreshError?.let { throw it }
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
