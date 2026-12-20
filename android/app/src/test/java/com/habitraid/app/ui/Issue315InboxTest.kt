package com.habitraid.app.ui

import com.habitraid.app.data.RaidReportNotice
import org.junit.Assert.assertEquals
import org.junit.Test

class Issue315InboxTest {
    @Test fun nicknameStaysCenteredUnlessTheEnergyChipNeedsRoom() {
        assertEquals(155, nicknameStart(360, 50, 48, 250))
        assertEquals(74, nicknameStart(280, 76, 48, 150))
        assertEquals(48, nicknameStart(280, 102, 48, 150))
    }

    @Test fun energyDistinguishesZeroFromPendingAndRetainsExactAccessibilityValue() {
        assertEquals("0", energyLabel(0, false).number)
        assertEquals("—", energyLabel(null, false).number)
        assertEquals("—", energyLabel(7, true).number)
        assertEquals("9999", energyLabel(9999, false).number)
        assertEquals(EnergyLabel("9999+", "当前行动点 ${Long.MAX_VALUE}"), energyLabel(Long.MAX_VALUE, false))
    }

    @Test fun oneLinkPerRunAndOpenedReportsRemainAvailable() {
        val inbox = RaidReportInboxState(listOf(
            RaidReportNotice("first", "a"), RaidReportNotice("second", "b"),
            RaidReportNotice("retry", "b")
        ))
        assertEquals(listOf(ReportLink("b", true), ReportLink("a", false)), inbox.links(setOf("a")))
        assertEquals(0, inbox.links(setOf("a", "b")).count { it.unread })
        assertEquals(2, inbox.links(emptySet()).count { it.unread })
    }

    @Test fun failedRefreshKeepsSavedLinksAndAnEmptyInboxHasNoBadge() {
        val empty = RaidReportInboxState(message = "刷新失败")
        assertEquals(emptyList<ReportLink>(), empty.links(emptySet()))
        val cached = empty.copy(notices = listOf(RaidReportNotice("first", "a")))
        assertEquals(listOf(ReportLink("a", true)), cached.links(emptySet()))
    }
}
