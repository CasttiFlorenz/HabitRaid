package com.habitraid.app

import org.junit.Assert.assertEquals
import org.junit.Test

class RegistrationCodeInputTest {
    @Test
    fun preservesLeadingZero() {
        assertEquals("042731", normalizeRegistrationCode("042731"))
    }

    @Test
    fun removesNonAsciiDigitsAndLimitsLength() {
        assertEquals("123456", normalizeRegistrationCode("a1-2 ５34567"))
    }
}
