package com.habitraid.app.ui

import com.habitraid.app.data.*
import org.junit.Assert.*
import org.junit.Test

class Issue242Test {
    private fun report(reason:String="Victory",reward:RaidReportReward?=RaidReportReward(RaidReportExperience(10,0,10,1,2),emptyList(),null))=
        RaidReport("r","completed",reason,"2026-12-19T05:00:00Z",0,13,1,0,reward)
    private fun state(r:RaidReport=report(),stage:RaidReportStage=RaidReportStage.Completed)=RaidReportState("r",stage,r)
    @Test fun victoryIncludesExperienceUpgradeAndContributionShare() {
        val result = reportContent(state())
        assertEquals("胜利", result.title)
        assertEquals(10L, result.reward!!.experience.amount)
        assertEquals("等级 1 → 2", result.levelChange)
        assertEquals(1f/13f, result.share!!, .0001f)
        assertEquals(13L, result.result!!.teamContribution)
    }

    @Test fun wipeAndTimeoutDoNotRepeatTheCauseInTheReward() {
        for ((reason, title) in mapOf("Wipe" to "全队倒地", "Timeout" to "时间耗尽")) {
            val result = reportContent(state(report(reason, RaidReportReward(
                RaidReportExperience(0,null,null,null,null), emptyList(), "raid_" + reason.lowercase()))))
            assertEquals(title, result.title)
            assertEquals("本场无奖励", result.noReward)
            assertEquals(1L, result.result!!.myContribution)
        }
    }

    @Test fun settlingHidesUnexpectedRewardAndFailedReadHidesStaleReport() {
        val pending = reportContent(state(stage = RaidReportStage.Settling))
        assertNotNull(pending.result)
        assertNull(pending.reward)
        val failed = reportContent(state(stage = RaidReportStage.Failed))
        assertEquals("报告读取失败", failed.title)
        assertNull(failed.result)
        assertNull(failed.reward)
        assertNull(reportContent(state().copy(runId = "another")).result)
    }

    @Test fun noContributionDoesNotInventAShareOrReward() {
        val result = reportContent(state(report(reward = RaidReportReward(
            RaidReportExperience(0,null,null,null,null), emptyList(), "no_contribution"))
            .copy(teamContribution = 0, myContribution = 0)))
        assertNull(result.share)
        assertEquals("本场未贡献，未获奖励", result.noReward)
        assertEquals(0L, result.reward!!.experience.amount)
    }

    @Test fun missingSnapshotsAndUnknownReasonsDoNotLeakTechnicalText() {
        val result = reportContent(state(report("FutureReason", RaidReportReward(
            RaidReportExperience(0,null,null,null,null), emptyList(), "no_recorded_grant")).copy(myFinalHp = null)))
        assertEquals("战斗结束", result.title)
        assertNull(result.levelChange)
        assertNull(result.result!!.myFinalHp)
        assertEquals("暂无奖励记录", result.noReward)
        assertEquals("本场无奖励", raidNoRewardReason("internal_error_code"))
    }

    @Test fun longRewardListKeepsAllItemsInOrder() {
        val items = List(40) { RaidReportItem("i$it", "medal", "奖励物品$it", "unknown") }
        val result = reportContent(state(report(reward = RaidReportReward(
            RaidReportExperience(10,0,10,1,1), items, null))))
        assertEquals(items, result.reward!!.items)
        assertNull(result.levelChange)
    }

    @Test fun profileEntryRequiresCompletedReportWithReward() {
        assertTrue(raidReportCanViewProfile(state()))
        for(stage in RaidReportStage.entries.filter{it!=RaidReportStage.Completed})assertFalse(raidReportCanViewProfile(state(stage=stage)))
        assertFalse(raidReportCanViewProfile(state(report(reward=null))))
    }
}
