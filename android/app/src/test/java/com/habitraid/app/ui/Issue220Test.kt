package com.habitraid.app.ui

import com.habitraid.app.data.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class Issue220Test {
    private val target=BattleTarget("s","r")
    private fun snapshot()=RaidBattleSnapshot("r",0,"active","2026-12-21T00:00:00Z",null,
        RaidBattleBoss("守护者",16,16,1),listOf(
            RaidBattleMember("a","甲",true,16,16,false,false,0,0,1,null),
            RaidBattleMember("b","乙",false,0,16,true,true,0,0,1,null)),
        0,1,RaidCosts(1,1,1,1),RaidBattleActions(true,true,false,true),"2026-12-19T16:00:00Z",null,emptyList())
    private fun state(s:RaidBattleSnapshot=snapshot())=RaidBattleState(target,s,RaidConnectionStatus.Live,serverNowMillis=raidInstant("2026-12-19T00:00:00Z"))
    @Test fun rescueCostAndTargetsAreSeparateFromHealingAndExcludeSelfAndExhausted() {
        val s=snapshot()
        assertEquals(1,raidActionCost(s,"rescue"));assertEquals(listOf("b"),raidActionTargets(s,"rescue").map{it.membershipId})
        assertTrue(raidActionTargets(s,"support").isEmpty());assertNull(raidActionDisabled(state(),"rescue"))
        val exhausted=s.copy(members=s.members.map{if(it.isMe)it else it.copy(canRescue=false,rescuesRemaining=0,rescueBlockedReason="raid_rescue_exhausted")})
        assertTrue(raidActionTargets(exhausted,"rescue").isEmpty());assertTrue(raidActionDisabled(state(exhausted),"rescue")!!.contains("耗尽"))
    }
    @Test fun downPlayerCannotSelectOrSendAnyActionButKeepsSnapshot()=runBlocking {
        val s=snapshot().copy(members=snapshot().members.map{if(it.isMe)it.copy(down=true,currentHp=0) else it})
        assertTrue(raidIsSpectating(s))
        assertTrue(raidSpectatorMessage(s).contains("剩余可被救援 1 次"))
        assertTrue(raidSpectatorMessage(s.copy(members=s.members.map{if(it.isMe)it.copy(rescuesRemaining=0) else it})).contains("次数已耗尽"))
        var sends=0;val scope=CoroutineScope(coroutineContext+SupervisorJob())
        val c=RaidActionController(scope,{state(s)},{sends++;error("must not send")},{},{})
        try { c.attach("a",target);listOf("attack","defense","support","rescue").forEach {
            assertTrue(raidActionDisabled(state(s),it)!!.contains("倒地"));c.select(it);c.confirm()
        };yield();assertEquals(0,sends);assertEquals(2,s.members.size) }finally{scope.cancel()}
    }
    @Test fun insufficientRescueOffersEligibleTargetAndClearReason() {
        val s=snapshot().let{it.copy(myBalance=0,actions=it.actions.copy(rescue=false),members=it.members.map{m->if(m.isMe)m else m.copy(canRescue=false,rescueBlockedReason="insufficient_action_points")})}
        assertEquals("行动点不足",raidActionDisabled(state(s),"rescue"));assertEquals(1,raidActionTargets(s,"rescue").size)
        assertTrue(raidRescueStatus(s.members.last()).contains("补点"))
    }
    @Test fun teammateRescueInvalidatesOldDraftWithoutSendingOrRetargeting()=runBlocking {
        var current=state();var sends=0;var refreshed=0
        val scope=CoroutineScope(coroutineContext+SupervisorJob());val c=RaidActionController(scope,{current},{sends++;error("must not send")},{refreshed++},{})
        try {
            c.attach("a",target);c.select("rescue");c.chooseTarget("b")
            val s=snapshot();current=state(s.copy(version=1,members=s.members.map{if(it.isMe)it else it.copy(down=false,currentHp=5,canRescue=false,rescuesRemaining=0)}))
            c.confirm();yield();assertEquals(0,sends);assertEquals(RaidActionStage.Stale,c.state.value.stage);assertEquals(1,refreshed)
        }finally{scope.cancel()}
    }
    @Test fun sameVersionTargetBecomingAliveStillCannotSubmit()=runBlocking {
        var current=state();var sends=0;val scope=CoroutineScope(coroutineContext+SupervisorJob())
        val c=RaidActionController(scope,{current},{sends++;error("must not send")},{},{})
        try {c.attach("a",target);c.select("rescue");c.chooseTarget("b")
            current=state(snapshot().let{it.copy(members=it.members.map{m->if(m.isMe)m else m.copy(down=false,currentHp=5,canRescue=false)})})
            c.confirm();yield();assertEquals(0,sends)
        }finally{scope.cancel()}
    }
    @Test fun rescueRestoresNormalActionsAndRetainsExhaustionExplanation() {
        val s=snapshot().let{it.copy(members=it.members.map{m->if(m.isMe)m.copy(down=false,currentHp=5) else m.copy(rescuesRemaining=0)})}
        assertFalse(raidIsSpectating(s));assertNull(raidActionDisabled(state(s),"attack"))
        assertEquals("救援次数已耗尽",raidRescueStatus(s.members.last()))
    }
    @Test fun endedOrDisconnectedReturnCannotRescue() {
        assertEquals("本场已结束",raidActionDisabled(state(snapshot().copy(phase="completed")),"rescue"))
        assertNotNull(raidActionDisabled(state().copy(connection=RaidConnectionStatus.Recovering),"rescue"))
    }
    @Test fun cancelDoesNotConsumeAndSuccessHasRescueSpecificMessage()=runBlocking {
        var sends=0;val scope=CoroutineScope(coroutineContext+SupervisorJob())
        val c=RaidActionController(scope,{state()},{p->sends++;RaidActionReceipt("id","r",p.input.requestId,"rescue",1,0,0,16,5,1,"b",null,5)},{},{})
        try {c.attach("a",target);c.select("rescue");c.chooseTarget("b");c.dismiss();assertEquals(0,sends)
            c.select("rescue");c.chooseTarget("b");c.confirm();withTimeout(2000){while(c.state.value.stage==RaidActionStage.Waiting)yield()}
            assertEquals(1,sends);assertTrue(c.state.value.message!!.contains("救援成功"))
        }finally{scope.cancel()}
    }
    @Test fun serverAlreadyRescuedAndExhaustedErrorsClearRequestAsStale()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob())
        try {for(code in listOf("raid_target_alive","raid_rescue_exhausted")) {
            val c=RaidActionController(scope,{state()},{throw ApiFailure(409,code)},{},{})
            c.attach("a",target);c.select("rescue");c.chooseTarget("b");c.confirm()
            withTimeout(2000){while(c.state.value.stage==RaidActionStage.Waiting)yield()}
            assertEquals(RaidActionStage.Stale,c.state.value.stage);assertNull(c.state.value.pending);assertTrue(c.state.value.message!!.contains("未扣费"))
        }}finally{scope.cancel()}
    }
}
