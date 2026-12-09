package com.habitraid.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RegistrationRulesTest {
    @Test fun validRegistrationInput() {
        assertTrue(RegistrationRules.canSubmit("new@example.com", "password123", "password123"))
    }

    @Test fun invalidInputCannotBeSubmitted() {
        assertFalse(RegistrationRules.canSubmit("invalid", "password123", "password123"))
        assertFalse(RegistrationRules.canSubmit("new@example.com", "short", "short"))
        assertFalse(RegistrationRules.canSubmit("new@example.com", "abcdefgh", "abcdefgh"))
        assertFalse(RegistrationRules.canSubmit("new@example.com", "12345678", "12345678"))
        assertFalse(RegistrationRules.canSubmit("new@example.com", "password123", "different"))
    }
}
