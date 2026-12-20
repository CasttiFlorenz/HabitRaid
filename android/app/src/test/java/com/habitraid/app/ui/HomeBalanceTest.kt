package com.habitraid.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeBalanceTest {
    @Test fun energyDistinguishesZeroFromPendingAndRetainsExactAccessibilityValue() {
        assertEquals("0", energyLabel(0, false).number)
        assertEquals("—", energyLabel(null, false).number)
        assertEquals("—", energyLabel(7, true).number)
        assertEquals("9999", energyLabel(9999, false).number)
        assertEquals(EnergyLabel("9999+", "当前行动点 ${Long.MAX_VALUE}"), energyLabel(Long.MAX_VALUE, false))
    }
}
