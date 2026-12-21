package com.habitraid.app.ui

import com.habitraid.app.data.ApiFailure
import com.habitraid.app.data.AuthRepository
import com.habitraid.app.data.AuthSession
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeViewModelTest {
    @Test fun profileIsClearedBeforeAnotherAccountSignsIn() {
        val model = HomeViewModel(FakeAuthRepository(), CoroutineScope(Dispatchers.Unconfined))
        model.login("a@example.com", "password123")
        model.refreshProfile()
        assertEquals("frame_default", model.state.value.showcase?.frame?.resource)
        assertEquals(emptyList<Any>(), model.state.value.showcase?.medals)
        model.signOut()
        assertEquals(null, model.state.value.showcase)
        model.login("b@example.com", "password123")
        assertEquals(null, model.state.value.showcase)
    }

    @Test fun logoutClearsCurrentAccountAndReturnsToLoginState() {
        val repository = FakeAuthRepository()
        val model = HomeViewModel(repository, CoroutineScope(Dispatchers.Unconfined))
        model.login("a@example.com", "password123")

        model.signOut()

        assertEquals(1, repository.logoutCalls)
        assertEquals(null, model.state.value.email)
        org.junit.Assert.assertNull(model.state.value.message)
        assertFalse(model.state.value.busy)
        model.refreshProfile()
        assertTrue(repository.profileTokens.isEmpty())
        assertEquals(null, HomeViewModel(repository, CoroutineScope(Dispatchers.Unconfined)).state.value.email)
    }

    @Test fun expiredLogoutAlsoClearsAccountButNetworkFailureCanRetry() {
        val repository = FakeAuthRepository().apply { logoutError = IOException("offline") }
        val model = HomeViewModel(repository, CoroutineScope(Dispatchers.Unconfined))
        model.login("a@example.com", "password123")

        model.signOut()
        assertEquals("a@example.com", model.state.value.email)
        assertEquals("无法确认退出，请检查网络后重试", model.state.value.message)

        repository.logoutError = ApiFailure(401)
        model.signOut()
        assertEquals(2, repository.logoutCalls)
        assertEquals(null, model.state.value.email)
        org.junit.Assert.assertNull(model.state.value.message)
    }

    @Test fun successfulRegistrationReturnsToLoginFlow() {
        val repository = FakeAuthRepository()
        val model = HomeViewModel(repository, CoroutineScope(Dispatchers.Unconfined))

        model.register("new@example.com", "password123", "012345")
        assertTrue(model.state.value.registrationSucceeded)
        org.junit.Assert.assertNull(model.state.value.message)
        assertEquals(null, model.state.value.email)

        model.login("new@example.com", "password123")
        assertEquals("new@example.com", model.state.value.email)
        assertFalse(model.state.value.registrationSucceeded)
    }

    @Test fun invalidCodeKeepsRecipientAndAllowsRegistrationRetry() {
        val repository = FakeAuthRepository()
        val model = HomeViewModel(repository, CoroutineScope(Dispatchers.Unconfined))
        model.sendRegistrationCode("new@example.com")
        assertEquals("new@example.com", model.state.value.codeSentTo)
        repository.registrationError = ApiFailure(400, "invalid_registration_code")

        model.register("new@example.com", "password123", "012345")
        assertFalse(model.state.value.registrationSucceeded)
        assertEquals("验证码无效或已过期", model.state.value.message)
        assertEquals("new@example.com", model.state.value.codeSentTo)

        repository.registrationError = null
        model.register("new@example.com", "password123", "012345")
        assertTrue(model.state.value.registrationSucceeded)
    }

    @Test fun duplicateEmailLeavesRegistrationAvailableForRetry() {
        val repository = FakeAuthRepository().apply { registrationError = ApiFailure(409) }
        val model = HomeViewModel(repository, CoroutineScope(Dispatchers.Unconfined))

        model.register("used@example.com", "password123", "012345")
        assertEquals("该邮箱已注册", model.state.value.message)
        assertFalse(model.state.value.busy)
        assertFalse(model.state.value.registrationSucceeded)
        assertEquals(null, model.state.value.email)

        repository.registrationError = null
        model.register("new@example.com", "password123", "012345")
        assertTrue(model.state.value.registrationSucceeded)
    }

    @Test fun profileCanBeReadAgainWithoutPassword() {
        val repository = FakeAuthRepository()
        val model = HomeViewModel(repository, CoroutineScope(Dispatchers.Unconfined))

        model.login("a@example.com", "password123")
        model.refreshProfile()
        model.refreshProfile()

        assertEquals("a@example.com", model.state.value.email)
        assertEquals(1, repository.loginCalls)
        assertEquals(listOf("test-token", "test-token"), repository.profileTokens)
        assertFalse(model.state.value.busy)
    }

    @Test fun expiredSessionReturnsToLogin() {
        val repository = FakeAuthRepository()
        val model = HomeViewModel(repository, CoroutineScope(Dispatchers.Unconfined))
        model.login("a@example.com", "password123")
        repository.profileError = ApiFailure(401)

        model.refreshProfile()

        assertEquals(null, model.state.value.email)
        assertEquals("登录已失效，请重新登录", model.state.value.message)
        model.refreshProfile()
        assertEquals(1, repository.profileTokens.size)
    }

    @Test fun wrongPasswordStaysOnLoginAndCorrectedPasswordOpensOwnHome() {
        val repository = FakeAuthRepository().apply { loginError = ApiFailure(401) }
        val model = HomeViewModel(repository, CoroutineScope(Dispatchers.Unconfined))

        model.login("a@example.com", "wrong-password")
        assertEquals(null, model.state.value.email)
        assertEquals("邮箱或密码错误，请修改后重试", model.state.value.message)
        assertFalse(model.state.value.busy)

        repository.loginError = null
        model.login("a@example.com", "correct-password")
        assertEquals("a@example.com", model.state.value.email)
        assertEquals(null, model.state.value.message)
        assertEquals(2, repository.loginCalls)
    }

    private class FakeAuthRepository : AuthRepository {
        var registrationError: ApiFailure? = null
        var profileError: ApiFailure? = null
        var loginError: ApiFailure? = null
        var logoutError: Exception? = null
        var logoutCalls = 0
        var loginCalls = 0
        val profileTokens = mutableListOf<String>()

        override suspend fun sendRegistrationCode(email: String) {}

        override suspend fun register(email: String, password: String, code: String) {
            assertEquals("012345", code)
            registrationError?.let { throw it }
        }

        override suspend fun login(email: String, password: String): AuthSession {
            loginCalls++
            loginError?.let { throw it }
            return AuthSession(email, "test-token")
        }

        override suspend fun currentAccount(accessToken: String): String {
            profileTokens += accessToken
            profileError?.let { throw it }
            return "a@example.com"
        }
        override suspend fun logout(accessToken: String) {
            logoutCalls++
            logoutError?.let { throw it }
        }
        override suspend fun refresh(email: String, refreshToken: String, requestId: java.util.UUID): AuthSession =
            throw ApiFailure(401)
    }
}
