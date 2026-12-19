package com.habitraid.app.ui

import com.habitraid.app.data.*
import org.junit.Assert.*
import org.junit.Test

class Issue242Test {
    private fun report(reason:String="Victory",reward:RaidReportReward?=RaidReportReward(RaidReportExperience(10,0,10,1,2),emptyList(),null))=
        RaidReport("r","completed",reason,"2026-12-19T05:00:00Z",0,13,1,0,reward)
    private fun state(r:RaidReport=report(),stage:RaidReportStage=RaidReportStage.Completed)=RaidReportState("r",stage,r)
    private fun text(s:RaidReportState)=raidReportSections(s).flatMap{listOf(it.title)+it.lines}.joinToString("\n")
    @Test fun victoryShowsResultThenPersonalRewardsThenContributionAndUpgrade() {
        val sections=raidReportSections(state())
        assertTrue(sections[0].title.contains("胜利"));assertEquals("本人奖励",sections[1].title);assertEquals("团队贡献",sections[2].title)
        assertTrue(sections[1].lines.any{it.contains("升级！等级 1 → 2")});assertTrue(sections[2].lines.contains("团队最终贡献 13"))
    }
    @Test fun wipeExplainsTeamDownAndFinalContributionWithoutTimeout() {
        val s=state(report("Wipe",RaidReportReward(RaidReportExperience(0,null,null,null,null),emptyList(),"raid_wipe")))
        val content=text(s);assertTrue(content.contains("全队倒地 · 团灭"));assertTrue(content.contains("全队角色均已倒地"))
        assertTrue(content.contains("本人最终贡献 1"));assertTrue(content.contains("本场无奖励"));assertFalse(content.contains("超时"))
    }
    @Test fun timeoutExplainsDeadlineAndDoesNotClaimWipe() {
        val content=text(state(report("Timeout",RaidReportReward(RaidReportExperience(0,null,null,null,null),emptyList(),"raid_timeout"))))
        assertTrue(content.contains("时间耗尽 · 超时"));assertTrue(content.contains("副本时限已到"));assertFalse(content.contains("团灭"))
    }
    @Test fun settlingDoesNotDisplayRewardEvenIfUnexpectedPayloadContainsIt() {
        val s=state(stage=RaidReportStage.Settling);val content=text(s)
        assertTrue(content.contains("结算处理中"));assertTrue(content.contains("奖励尚未确定"))
        assertFalse(content.contains("经验增量"));assertFalse(content.contains("本场无物品"));assertFalse(raidReportCanViewProfile(s))
    }
    @Test fun failedReadIsDistinctFromNoRewardAndHidesStalePayload() {
        val s=state(stage=RaidReportStage.Failed).copy(message="报告读取失败，请重试")
        val content=text(s);assertTrue(content.contains("报告读取失败"));assertFalse(content.contains("经验增量"))
        assertFalse(content.contains("本场无奖励"));assertFalse(content.contains("胜利"));assertFalse(raidReportCanViewProfile(s))
    }
    @Test fun zeroContributionHasUnderstandableNoRewardReason() {
        val content=text(state(report(reward=RaidReportReward(RaidReportExperience(0,null,null,null,null),emptyList(),"no_contribution"))))
        assertTrue(content.contains("本人无贡献，本场无奖励"));assertTrue(content.contains("经验增量 +0"))
    }
    @Test fun missingHistoricalSnapshotsDoNotInventLevelOrLife() {
        val s=state(report(reward=RaidReportReward(RaidReportExperience(0,null,null,null,null),emptyList(),"no_recorded_grant")).copy(myFinalHp=null))
        val content=text(s);assertTrue(content.contains("历史记录未提供"));assertTrue(content.contains("没有等级变更快照"));assertFalse(content.contains("等级 0"))
    }
    @Test fun longRewardListKeepsAllNamesInDisplayOrder() {
        val items=List(40){RaidReportItem("i$it","medal","奖励物品$it","unknown")}
        val section=raidReportSections(state(report(reward=RaidReportReward(RaidReportExperience(10,0,10,1,2),items,null))))[1]
        assertEquals(40,section.lines.count{it.startsWith("获得：")});assertTrue(section.lines.last().contains("奖励物品39"))
    }
    @Test fun unknownReasonNeverBecomesVictory() {
        val title=raidReportSections(state(report("FutureReason"))).first().title
        assertTrue(title.contains("未知结束原因"));assertFalse(title.contains("胜利"))
    }
    @Test fun profileEntryRequiresCompletedReportWithReward() {
        assertTrue(raidReportCanViewProfile(state()))
        for(stage in RaidReportStage.entries.filter{it!=RaidReportStage.Completed})assertFalse(raidReportCanViewProfile(state(stage=stage)))
        assertFalse(raidReportCanViewProfile(state(report(reward=null))))
    }
}
