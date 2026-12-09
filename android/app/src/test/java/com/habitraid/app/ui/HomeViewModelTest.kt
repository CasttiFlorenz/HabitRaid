package com.habitraid.app.ui

import com.habitraid.app.data.ApiFailure
import com.habitraid.app.data.AuthRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeViewModelTest {
    @Test fun successfulRegistrationReturnsToLoginFlow() {
        val repository = FakeAuthRepository()
        val model = HomeViewModel(repository, CoroutineScope(Dispatchers.Unconfined))

        model.submit("new@example.com", "password123", register = true)
        assertTrue(model.state.value.registrationSucceeded)
        assertEquals("注册成功，请登录", model.state.value.message)
        assertEquals(null, model.state.value.email)

        model.submit("new@example.com", "password123", register = false)
        assertEquals("new@example.com", model.state.value.email)
        assertFalse(model.state.value.registrationSucceeded)
    }

    @Test fun duplicateEmailLeavesRegistrationAvailableForRetry() {
        val repository = FakeAuthRepository().apply { registrationError = ApiFailure(409) }
        val model = HomeViewModel(repository, CoroutineScope(Dispatchers.Unconfined))

        model.submit("used@example.com", "password123", register = true)
        assertEquals("该邮箱已注册", model.state.value.message)
        assertFalse(model.state.value.busy)
        assertFalse(model.state.value.registrationSucceeded)
        assertEquals(null, model.state.value.email)

        repository.registrationError = null
        model.submit("new@example.com", "password123", register = true)
        assertTrue(model.state.value.registrationSucceeded)
    }

    private class FakeAuthRepository : AuthRepository {
        var registrationError: ApiFailure? = null

        override suspend fun register(email: String, password: String) {
            registrationError?.let { throw it }
        }

        override suspend fun login(email: String, password: String): String = email
    }
}
