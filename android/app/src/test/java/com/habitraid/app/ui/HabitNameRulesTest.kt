package com.habitraid.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HabitNameRulesTest {
    @Test fun invalidNamesDisableContinue() {
        assertFalse(HabitNameRules.isValid("   "))
        assertFalse(HabitNameRules.isValid("A"))
        assertFalse(HabitNameRules.isValid("A".repeat(31)))
        assertFalse(HabitNameRules.isValid(" A "))
    }

    @Test fun validNamesEnableContinue() {
        assertTrue(HabitNameRules.isValid("AB"))
        assertTrue(HabitNameRules.isValid("A".repeat(30)))
        assertEquals("每天读书", HabitNameRules.normalize("  每天读书  "))
        assertTrue(HabitNameRules.isValid("😀".repeat(30)))
        assertFalse(HabitNameRules.isValid("😀".repeat(31)))
    }
}
