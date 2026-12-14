package com.habitraid.app.ui

import com.habitraid.app.data.ApiFailure
import com.habitraid.app.data.AuthRepository
import com.habitraid.app.data.AuthSession
import com.habitraid.app.data.SessionStore
import com.habitraid.app.data.StoredSession
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionRestoreTest {
    private val now = 1_800_000_000_000L

    @Test fun firstLaunchWithoutCredentialsShowsLogin() {
        val store = FakeStore()
        val model = model(FakeAuth(), store)
        model.restoreSession()
        assertNull(model.state.value.email)
        assertFalse(model.state.value.restoring)
    }

    @Test fun validAccessTokenRestoresAccountWithoutRefresh() {
        val store = FakeStore(StoredSession(session(now + 120_000)))
        val auth = FakeAuth()
        val model = model(auth, store)
        model.restoreSession()
        assertEquals("a@example.com", model.state.value.email)
        assertEquals(1, auth.profileCalls)
        assertEquals(0, auth.refreshIds.size)
    }

    @Test fun expiredAccessTokenRefreshesAndStoresRotatedCredentials() {
        val store = FakeStore(StoredSession(session(now - 1)))
        val auth = FakeAuth()
        val model = model(auth, store)
        model.restoreSession()
        assertEquals("a@example.com", model.state.value.email)
        assertEquals(1, auth.refreshIds.size)
        assertEquals("new-refresh", store.value?.session?.refreshToken)
        assertNull(store.value?.pendingRefreshId)
    }

    @Test fun pendingRefreshKeepsLoadingStateUntilItCompletes() {
        val store = FakeStore(StoredSession(session(now - 1)))
        val auth = FakeAuth().apply { pendingRefresh = CompletableDeferred() }
        val model = model(auth, store)
        model.restoreSession()
        assertTrue(model.state.value.restoring)
        assertNull(model.state.value.email)
        auth.pendingRefresh!!.complete(Unit)
        assertFalse(model.state.value.restoring)
        assertEquals("a@example.com", model.state.value.email)
    }

    @Test fun networkFailureRetainsRefreshCredentialAndRequestIdForRetry() {
        val store = FakeStore(StoredSession(session(now - 1)))
        val auth = FakeAuth().apply { refreshError = IOException("offline") }
        val model = model(auth, store)
        model.restoreSession()
        val pending = store.value?.pendingRefreshId
        assertEquals("refresh-a", store.value?.session?.refreshToken)
        assertEquals("网络不可用，请重试恢复登录", model.state.value.message)
        auth.refreshError = null
        model.restoreSession()
        assertEquals(auth.refreshIds[0], auth.refreshIds[1])
        assertEquals(pending, auth.refreshIds[1].toString())
        assertEquals("a@example.com", model.state.value.email)
    }

    @Test fun expiredSessionOrUnavailableLocalCredentialShowsLogin() {
        val expired = FakeStore(StoredSession(session(now - 1, now - 1)))
        val model = model(FakeAuth(), expired)
        model.restoreSession()
        assertNull(model.state.value.email)
        assertNull(expired.value)

        val unavailable = FakeStore().apply { unavailable = true }
        model(FakeAuth(), unavailable).also {
            it.restoreSession()
            assertNull(it.state.value.email)
            assertFalse(it.state.value.restoring)
        }
    }

    @Test fun rejectedRefreshClearsStoredSession() {
        val store = FakeStore(StoredSession(session(now - 1)))
        val model = model(FakeAuth().apply { refreshError = ApiFailure(401) }, store)
        model.restoreSession()
        assertNull(model.state.value.email)
        assertNull(store.value)
    }

    private fun session(accessExpiry: Long, sessionExpiry: Long = now + 1_000_000) =
        AuthSession("a@example.com", "access-a", "refresh-a", accessExpiry, sessionExpiry)

    private fun model(auth: AuthRepository, store: SessionStore) =
        HomeViewModel(auth, CoroutineScope(Dispatchers.Unconfined), sessionStore = store, nowMillis = { now })

    private class FakeStore(var value: StoredSession? = null) : SessionStore {
        var unavailable = false
        override fun read(): StoredSession? {
            if (unavailable) throw IllegalStateException("key unavailable")
            return value
        }
        override fun write(value: StoredSession) { this.value = value }
        override fun clear(): Boolean { value = null; return true }
    }

    private class FakeAuth : AuthRepository {
        var profileCalls = 0
        var refreshError: Exception? = null
        var pendingRefresh: CompletableDeferred<Unit>? = null
        val refreshIds = mutableListOf<UUID>()
        override suspend fun sendRegistrationCode(email: String) = Unit
        override suspend fun register(email: String, password: String, code: String) = Unit
        override suspend fun login(email: String, password: String) = AuthSession(email, "access-a")
        override suspend fun currentAccount(accessToken: String): String {
            profileCalls++
            return "a@example.com"
        }
        override suspend fun refresh(email: String, refreshToken: String, requestId: UUID): AuthSession {
            refreshIds += requestId
            pendingRefresh?.await()
            refreshError?.let { throw it }
            return AuthSession(email, "new-access", "new-refresh", 1_800_000_500_000, 1_800_001_000_000)
        }
        override suspend fun logout(accessToken: String) = Unit
    }
}
