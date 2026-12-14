package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SignOutSafetyTest {
    private val scope get() = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Test fun expiredAccessRefreshesThenRevokesCurrentDevice() {
        val auth = Auth().apply { expired = true }
        val store = Store()
        val model = model(auth, store)
        model.login("a@example.com", "password123")
        model.signOut()
        assertEquals(listOf("access-a", "access-b"), auth.logoutTokens)
        assertEquals(1, auth.refreshIds.size)
        assertTrue(auth.revoked)
        assertNull(model.state.value.email)
        assertNull(store.value)
        assertEquals("已退出登录", model.state.value.message)
    }

    @Test fun revokedRefreshSessionIsSafeToClear() {
        val auth = Auth().apply { expired = true; refreshError = ApiFailure(401) }
        val store = Store()
        val model = model(auth, store)
        model.login("a@example.com", "password123")
        model.signOut()
        assertNull(store.value)
        assertNull(model.state.value.email)
        assertEquals("已退出登录", model.state.value.message)
    }

    @Test fun failedRefreshKeepsPendingIdAndDoesNotClaimRevocation() {
        val auth = Auth().apply { expired = true; refreshError = IOException("offline") }
        val store = Store()
        val model = model(auth, store)
        model.login("a@example.com", "password123")
        model.signOut()
        val pending = store.value!!.pendingRefreshId
        assertNotNull(pending)
        assertFalse(auth.revoked)
        assertEquals("无法确认退出，请检查网络后重试", model.state.value.message)
        auth.refreshError = null
        model.signOut()
        assertEquals(auth.refreshIds[0], auth.refreshIds[1])
        assertTrue(auth.revoked)
        assertNull(store.value)
    }

    @Test fun serviceFailureDuringRefreshIsRetryable() {
        val auth = Auth().apply { expired = true; refreshError = ApiFailure(503) }
        val model = model(auth, Store())
        model.login("a@example.com", "password123")
        model.signOut()
        assertEquals("a@example.com", model.state.value.email)
        assertEquals("退出未完成，请重试", model.state.value.message)
        assertFalse(model.state.value.busy)
    }

    @Test fun revocationFailureAfterRotationRetriesWithNewCredential() {
        val auth = Auth().apply { expired = true; logoutError = IOException("offline") }
        val store = Store()
        val model = model(auth, store)
        model.login("a@example.com", "password123")
        model.signOut()
        assertEquals("refresh-b", store.value!!.session.refreshToken)
        auth.logoutError = null
        model.signOut()
        assertEquals(listOf("access-a", "access-b", "access-b"), auth.logoutTokens)
        assertEquals(1, auth.refreshIds.size)
        assertTrue(auth.revoked)
    }

    @Test fun inFlightRotationIsUsedForRevocationWithoutRestoringLogin() {
        val auth = Auth().apply { gate = CompletableDeferred() }
        val store = Store()
        val model = model(auth, store, unauthorizedHabits = true)
        model.login("a@example.com", "password123")
        model.refreshHabits()
        model.signOut()
        assertTrue(model.state.value.busy)
        assertTrue(auth.logoutTokens.isEmpty())
        auth.gate!!.complete(Unit)
        assertEquals(listOf("access-b"), auth.logoutTokens)
        assertNull(model.state.value.email)
        assertNull(store.value)
        assertTrue(auth.revoked)
        model.login("b@example.com", "password123")
        assertEquals("b@example.com", model.state.value.email)
    }

    @Test fun pendingRotationResponseLostBeforeLogoutReusesOriginalId() {
        val auth = Auth().apply { refreshError = IOException("lost response") }
        val store = Store()
        val model = model(auth, store, unauthorizedHabits = true)
        model.login("a@example.com", "password123")
        model.refreshHabits()
        val pending = store.value!!.pendingRefreshId
        auth.expired = true
        auth.refreshError = null
        model.signOut()
        assertEquals(pending, auth.refreshIds.last().toString())
        assertTrue(auth.revoked)
    }

    @Test fun duplicateSignOutDoesNotSendDuplicateRevocation() {
        val auth = Auth().apply { logoutGate = CompletableDeferred() }
        val model = model(auth, Store())
        model.login("a@example.com", "password123")
        model.signOut()
        model.signOut()
        auth.logoutGate!!.complete(Unit)
        assertEquals(1, auth.logoutTokens.size)
        assertNull(model.state.value.email)
    }

    @Test fun lateUnauthorizedRetryFromOldAccountCannotClearNewLogin() {
        val gate = CompletableDeferred<Unit>()
        val auth = Auth()
        var detailCalls = 0
        val model = HomeViewModel(auth, scope, object : HabitRepository {
            override suspend fun listHabits(accessToken: String) = emptyList<HabitSummary>()
            override suspend fun createHabit(accessToken: String, name: String, requestId: UUID) = Unit
            override suspend fun habitDetail(accessToken: String, id: String): HabitSummary {
                detailCalls++
                if (detailCalls == 1) throw ApiFailure(401)
                gate.await()
                throw ApiFailure(401)
            }
        }, Store())
        model.login("a@example.com", "password123")
        model.openHabit(HabitSummary("h1", "reading"))
        assertEquals(2, detailCalls)
        model.signOut()
        model.login("b@example.com", "password123")
        gate.complete(Unit)
        assertEquals("b@example.com", model.state.value.email)
        assertNull(model.habitDetail.value.habit)
    }

    @Test fun deletionReturningFalseHidesDataAndOffersCleanupRetry() = cleanupFailure(false)
    @Test fun deletionThrowingHidesDataAndOffersCleanupRetry() = cleanupFailure(true)

    private fun cleanupFailure(throws: Boolean) {
        val auth = Auth()
        val store = Store().apply { failClear = true; throwClear = throws }
        val model = model(auth, store)
        model.login("a@example.com", "password123")
        model.refreshProfile()
        model.refreshHabits()
        assertNotNull(model.state.value.showcase)
        assertFalse(model.habitList.value.items.isEmpty())
        model.signOut()
        assertTrue(auth.revoked)
        assertNull(model.state.value.email)
        assertNull(model.state.value.showcase)
        assertTrue(model.habitList.value.items.isEmpty())
        assertNull(model.habitDetail.value.habit)
        assertTrue(model.squadPanel.value.page.items.isEmpty())
        assertTrue(model.state.value.cleanupRequired)
        assertEquals("本机登录状态清理失败，请重试清理", model.state.value.message)
        assertNotNull(store.value)
        model.login("b@example.com", "password123")
        model.restoreSession()
        assertNull(model.state.value.email)
        assertEquals(1, auth.loginCalls)
        store.failClear = false
        model.retrySessionCleanup()
        assertEquals(2, store.clearCalls)
        assertFalse(model.state.value.cleanupRequired)
        assertNull(store.value)
        assertEquals(1, auth.logoutTokens.size)
        val cold = model(auth, store)
        cold.restoreSession()
        assertNull(cold.state.value.email)
        model.login("b@example.com", "password123")
        assertEquals("b@example.com", model.state.value.email)
    }

    @Test fun coldStartWithUnremovedRevokedCredentialDoesNotRestoreAccount() {
        val auth = Auth()
        val store = Store().apply { failClear = true }
        model(auth, store).also { it.login("a@example.com", "password123"); it.signOut() }
        val cold = model(auth, store)
        cold.restoreSession()
        assertNull(cold.state.value.email)
        assertTrue(cold.state.value.cleanupRequired)
        store.failClear = false
        cold.retrySessionCleanup()
        assertNull(store.value)
    }

    @Test fun expiredSavedSessionWithDeletionFailureOffersCleanup() {
        val store = Store().apply {
            value = StoredSession(AuthSession("a@example.com", "access-a", "refresh-a", 0, 0))
            failClear = true
        }
        val model = model(Auth(), store)
        model.restoreSession()
        assertTrue(model.state.value.cleanupRequired)
        assertNull(model.state.value.email)
    }

    private fun model(auth: Auth, store: Store, unauthorizedHabits: Boolean = false) = HomeViewModel(
        auth, scope, object : HabitRepository {
            override suspend fun listHabits(accessToken: String): List<HabitSummary> {
                if (unauthorizedHabits) throw ApiFailure(401)
                return listOf(HabitSummary("h1", "reading"))
            }
            override suspend fun createHabit(accessToken: String, name: String, requestId: UUID) = Unit
        }, store
    )

    private class Store : SessionStore {
        var value: StoredSession? = null
        var failClear = false
        var throwClear = false
        var clearCalls = 0
        override fun read() = value
        override fun write(value: StoredSession) { this.value = value }
        override fun clear(): Boolean {
            clearCalls++
            if (failClear && throwClear) throw IOException("storage unavailable")
            if (failClear) return false
            value = null
            return true
        }
    }

    private class Auth : AuthRepository {
        var expired = false
        var revoked = false
        var loginCalls = 0
        var refreshError: Exception? = null
        var logoutError: Exception? = null
        var gate: CompletableDeferred<Unit>? = null
        var logoutGate: CompletableDeferred<Unit>? = null
        val logoutTokens = mutableListOf<String>()
        val refreshIds = mutableListOf<UUID>()
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String): AuthSession {
            loginCalls++
            revoked = false
            return AuthSession(email, "access-a", "refresh-a")
        }
        override suspend fun currentAccount(accessToken: String): String {
            if (revoked) throw ApiFailure(401)
            return "a@example.com"
        }
        override suspend fun refresh(email: String, refreshToken: String, requestId: UUID): AuthSession {
            refreshIds += requestId
            gate?.await()
            refreshError?.let { throw it }
            if (revoked) throw ApiFailure(401)
            return AuthSession(email, "access-b", "refresh-b")
        }
        override suspend fun logout(accessToken: String) {
            logoutTokens += accessToken
            logoutGate?.await()
            if (expired && accessToken == "access-a") throw ApiFailure(401)
            logoutError?.let { throw it }
            revoked = true
        }
    }
}
