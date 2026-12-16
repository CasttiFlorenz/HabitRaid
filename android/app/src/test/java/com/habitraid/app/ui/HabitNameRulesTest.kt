package com.habitraid.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HabitNameRulesTest {
    @Test fun invalidNamesDisableContinue() {
        assertFalse(HabitNameRules.isValid("   "))
        assertFalse(HabitNameRules.isValid("A"))
        assertFalse(HabitNameRules.isValid("A".repeat(101)))
        assertFalse(HabitNameRules.isValid(" A "))
    }

    @Test fun validNamesEnableContinue() {
        assertTrue(HabitNameRules.isValid("AB"))
        assertTrue(HabitNameRules.isValid("A".repeat(100)))
        assertTrue(HabitNameRules.isValid("阅".repeat(100)))
        assertFalse(HabitNameRules.isValid("阅".repeat(101)))
        assertEquals("每天读书", HabitNameRules.normalize("  每天读书  "))
        assertTrue(HabitNameRules.isValid("😀".repeat(100)))
        assertFalse(HabitNameRules.isValid("😀".repeat(101)))
    }
}
