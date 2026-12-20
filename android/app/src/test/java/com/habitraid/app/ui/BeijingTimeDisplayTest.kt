package com.habitraid.app.ui

import com.habitraid.app.data.ActionPointKind
import com.habitraid.app.data.ActionPointListItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BeijingTimeDisplayTest {
    @Test fun timestampsWithDifferentOffsetsPreserveTheInstantAndRollOverAtBeijingMidnight() {
        assertEquals("2026-12-31 23:59（北京时间）", beijingTime("2026-12-31T15:59:59.9999999Z"))
        val midnight = "2027-01-01 00:00（北京时间）"
        listOf("2026-12-31T16:00:00Z", "2026-12-31T11:00:00-05:00", "2027-01-01T00:00:00+08:00")
            .forEach { raw ->
                assertEquals(midnight, beijingTime(raw))
                assertEquals(raidInstant(raw), beijingDateTime(raw)?.toInstant()?.toEpochMilli())
            }
    }

    @Test fun fixedOffsetAlsoAppliesDuringHistoricalDaylightSavingTime() {
        assertEquals("1990-07-01 08:00（北京时间）", beijingTime("1990-07-01T00:00:00Z"))
    }

    @Test fun datesAndUnqualifiedTimesAreNeverInterpretedAsDeviceLocalTime() {
        assertNull(beijingDateTime("2026-12-20"))
        assertNull(beijingDateTime("2026-12-20T00:00:00"))
        assertEquals("时间待查询", beijingTime(null))
    }

    @Test fun ledgerShowsBeijingTimeAndDoesNotLeakAnInvalidTimestamp() {
        val row = ActionPointListItem("credit", ActionPointKind.CheckInIncome, "打卡收入",
            "Credit", 3L, "2026-12-19T16:15:00Z", null)
        assertEquals("2026-12-20 00:15（北京时间）", ledgerRowContent(row).time)
        assertEquals("时间暂不可用，请刷新", ledgerRowContent(row.copy(postedAtUtc = "invalid")).time)
    }
}
