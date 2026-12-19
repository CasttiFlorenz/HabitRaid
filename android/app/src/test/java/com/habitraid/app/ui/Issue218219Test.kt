package com.habitraid.app.ui

import com.habitraid.app.data.*
import kotlinx.coroutines.*
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class Issue218219Test {
    private val target=BattleTarget("s","original")
    private fun snapshot(phase:String="active")=RaidBattleSnapshot("original",2,phase,"2026-12-20T08:00:00Z",null,
        RaidBattleBoss("Habits守护者",16,16,1),listOf(RaidBattleMember("me","本人",true,14,16,false,false,0,0,1,null)),
        0,1,RaidCosts(1,1,1,1),RaidBattleActions(true,true,false,false),"2026-12-19T16:00:00Z",RaidBattleRisk(1,2,0,2),emptyList(),
        "2026-12-19T01:00:00Z",RaidRiskSummary("2026-12-19",3,1,1,1))
    @Test fun ownRiskExplainsTodayAndWeeklyExemptionWithoutInferringTeammateHabits() {
        val text=raidRiskExplanation(snapshot())
        assertTrue(text.contains("今日已打卡 1"));assertTrue(text.contains("周目标达标豁免 1"));assertTrue(text.contains("预计漏打 1"))
        assertFalse(text.contains("队友"));assertTrue(raidRiskExplanation(snapshot().copy(myRiskSummary=null)).contains("暂无数据不代表"))
    }
    @Test fun actualDamageAndShieldRemainReadableWithoutAnyAnimation() {
        val text=raidNightExplanation(RaidNightCause(2,1,4,2,16,14))
        assertTrue(text.contains("护盾实际减免 2"));assertTrue(text.contains("实际扣血 2"));assertTrue(text.contains("周目标豁免 1"))
        assertTrue(raidNightExplanation(RaidNightCause(5,0,10,0,3,0)).contains("实际扣血 3"))
    }
    @Test fun yesterdayUsesBeijingDateAndDeduplicatedReports() {
        val night=RaidBattleEvent("night","2026-12-18T16:00:00Z",2,null,null,null,"2026-12-18",emptyList(),RaidNightCause(1,0,2,0,16,14))
        val s=snapshot().copy(serverTime="2026-12-18T16:00:01Z",recentEvents=listOf(night,night))
        assertEquals("2026-12-18",raidYesterdayReport(s)?.businessDate)
        assertNull(raidYesterdayReport(s.copy(serverTime=null)))
    }
    @Test fun pixelAssetsHaveExplicitFallbackForUnsupportedRole() {
        assertNotNull(raidPixelResource("boss"));assertNotNull(raidPixelResource("member"));assertNull(raidPixelResource("missing"))
    }
    @Test fun confirmationNamesActualTargetAndNeverSubstitutesMissingMember() {
        assertTrue(raidConfirmationTarget(snapshot(),RaidActionDraft(target,2,"attack")).contains("Habits守护者"))
        assertTrue(raidConfirmationTarget(snapshot(),RaidActionDraft(target,2,"defense","me")).contains("本人"))
        assertEquals("请选择实际目标",raidConfirmationTarget(snapshot(),RaidActionDraft(target,2,"support","foreign")))
    }
    @Test fun noEligibleHabitsHasExplanationButUnloadedDataIsNotEmpty() {
        assertTrue(raidCheckInOptions(HabitListState()).message.contains("没有可立即打卡"))
        assertTrue(raidCheckInOptions(HabitListState(items=listOf(HabitSummary("h","习惯")))).message.contains("尚未加载完整"))
    }
    @Test fun actionableHabitFilteringDoesNotIncludeCompletedOrUnconfigured() {
        val h=HabitSummary("h","计数")
        val plan=CheckInPlan("h",1,"count",1,1,null,"次")
        val p=WeeklyProgress(0,1,false,false)
        val list=HabitListState(items=listOf(h),cards=mapOf("h" to HabitHomeCard(plan,p)))
        assertEquals(listOf(h),raidCheckInOptions(list).habits)
        assertTrue(raidCheckInOptions(list.copy(cards=mapOf("h" to HabitHomeCard(plan,p.copy(todayAchieved=true))))).habits.isEmpty())
    }
    @Test fun returnReadsOriginalRunAndLatestPhaseBalanceWithoutCreatingRun()=runBlocking {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);val requested=mutableListOf<BattleTarget>();var result:RaidBattleSnapshot?=null
        val c=RaidCheckInReturnController(scope,{requested+=it;snapshot("completed").copy(myBalance=9)},{_,s->result=s},{})
        try {c.begin("a",target,null);c.resume("a");assertEquals(listOf(target),requested)
            assertEquals("completed",result?.phase);assertEquals(9L,result?.myBalance);assertNull(c.state.value)
        }finally{scope.cancel()}
    }
    @Test fun returnFailureKeepsTicketAndCanRetry() {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);var fail=true;var completed=0
        val c=RaidCheckInReturnController(scope,{if(fail)throw IOException();snapshot()},{_,_->completed++},{})
        try {c.begin("a",target,null);c.resume("a");assertNotNull(c.state.value?.message);assertEquals(0,completed)
            fail=false;c.resume("a");assertEquals(1,completed)
        }finally{scope.cancel()}
    }
    @Test fun accountChangeAndLateReadCannotRestoreOldScene()=runBlocking {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);val gate=CompletableDeferred<RaidBattleSnapshot>();var completed=0
        val c=RaidCheckInReturnController(scope,{withContext(NonCancellable){gate.await()}},{_,_->completed++},{})
        try {c.begin("a",target,null);c.resume("b");assertFalse(c.state.value!!.loading)
            c.resume("a");c.clear();gate.complete(snapshot());delay(10);assertNull(c.state.value);assertEquals(0,completed)
        }finally{scope.cancel()}
    }
    @Test fun wrongRunReadCannotReplaceReturnTarget() {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);var completed=0
        val c=RaidCheckInReturnController(scope,{snapshot().copy(runId="other")},{_,_->completed++},{})
        try{c.begin("a",target,null);c.resume("a");assertEquals(0,completed);assertEquals("original",c.state.value?.target?.runId)}finally{scope.cancel()}
    }
    @Test fun navigatingDuringReturnInterruptsLateReadButKeepsOriginalTicket()=runBlocking {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);val gate=CompletableDeferred<RaidBattleSnapshot>();var completed=0
        val c=RaidCheckInReturnController(scope,{withContext(NonCancellable){gate.await()}},{_,_->completed++},{})
        try{c.begin("a",target,null);c.resume("a");c.interrupt();gate.complete(snapshot());delay(10)
            assertEquals(0,completed);assertEquals("original",c.state.value?.target?.runId);assertFalse(c.state.value!!.loading)
        }finally{scope.cancel()}
    }
    @Test fun parserReadsPrivateNightAndWeeklySummaryAndAllowsLegacyMissingCause() {
        val raw="""{"runId":"original","version":2,"phase":"active","endsAt":"2026-12-20T08:00:00Z",
            "boss":{"name":"Habits守护者","currentHp":16,"maxHp":16,"defense":1},"members":[],"teamContribution":0,"myBalance":0,
            "costs":{"attack":1,"defense":1,"support":1,"rescue":1,"unit":"action_points"},"actions":{"attack":false,"defense":false,"support":false,"rescue":false},
            "myRiskSummary":{"businessDate":"2026-12-19","totalHabits":3,"checkedToday":1,"weeklyExempt":1,"missed":1,"weeklyTargetMet":2},
            "recentEvents":[{"kind":"night","at":"2026-12-18T16:00:00Z","businessDate":"2026-12-18","team":[],
                "myNight":{"missed":2,"weeklyExempt":1,"rawDamage":4,"mitigated":2,"hpBefore":16,"hpAfter":14}}]}"""
        val parsed=parseRaidBattle(raw)
        assertEquals(2,parsed.myRiskSummary?.weeklyTargetMet);assertEquals(2,parsed.recentEvents.single().myNight?.mitigated)
        val legacy=org.json.JSONObject(raw);legacy.getJSONArray("recentEvents").getJSONObject(0).remove("myNight")
        assertNull(parseRaidBattle(legacy.toString()).recentEvents.single().myNight)
    }
}
