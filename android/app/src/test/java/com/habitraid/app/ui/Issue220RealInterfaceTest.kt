package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.File
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class Issue220RealInterfaceTest {
    @Test fun downObserverReceivesRescueAndOldSelectionCannotChargeAgain()=runBlocking {
        assumeTrue(System.getenv("HABITRAID_RESCUE_ACCEPTANCE")=="1")
        fun env(key:String)=requireNotNull(System.getenv("HABITRAID_RAID_"+key))
        val repo=ServerRepository(env("BASE"));val a=env("LEADER");val b=env("MEMBER")
        val target=BattleTarget(env("SQUAD"),env("RUN"));val scope=CoroutineScope(coroutineContext+SupervisorJob())
        val monitor=RaidBattleMonitor(scope,{repo.raidBattle(b,it.squadId,it.runId)},{b},SignalRRaidTransport(env("BASE")),{fail("Auth failed")})
        var current=RaidBattleState(target,repo.raidBattle(a,target.squadId,target.runId),RaidConnectionStatus.Live,
            serverNowMillis=raidInstant(repo.raidBattle(a,target.squadId,target.runId).serverTime))
        var sends=0
        fun controller()=RaidActionController(scope,{current},{p->sends++;repo.raidAction(a,p.squadId,p.runId,p.input)},{},{fail("Auth failed")})
        val actions=controller();val old=controller()
        suspend fun await(test:()->Boolean)=withTimeout(20_000){while(!test())delay(10)}
        try {
            monitor.open(target)
            await{monitor.state.value.connection==RaidConnectionStatus.Live && monitor.state.value.snapshot!=null && !monitor.state.value.refreshing}
            val down=monitor.state.value.snapshot!!;assertTrue(raidIsSpectating(down));assertNotNull(raidActionDisabled(monitor.state.value,"attack"))
            val victim=current.snapshot!!.members.single{!it.isMe};assertTrue(victim.down)
            for(c in listOf(actions,old)){c.attach("a",target);c.select("rescue");c.chooseTarget(victim.membershipId)}
            actions.confirm();await{actions.state.value.stage!=RaidActionStage.Waiting}
            assertEquals(RaidActionStage.Success,actions.state.value.stage)
            await{monitor.state.value.snapshot?.version==1 && !monitor.state.value.refreshing}
            val revived=monitor.state.value.snapshot!!;val me=revived.members.single{it.isMe}
            assertFalse(raidIsSpectating(revived));assertEquals(4,me.currentHp);assertEquals(0,me.rescuesRemaining)
            assertEquals(3,revived.myRisk?.expectedDamage)
            assertEquals(2,revived.effects?.inspirationStacks)
            assertEquals(20,revived.effects?.bonusPercent)
            assertEquals(6,revived.effects?.attack)
            assertNull(raidActionDisabled(monitor.state.value,"attack"))
            current=current.copy(snapshot=repo.raidBattle(a,target.squadId,target.runId))
            val balance=current.snapshot!!.myBalance;old.confirm();delay(100)
            assertEquals(RaidActionStage.Stale,old.state.value.stage);assertEquals(1,sends)
            val final=repo.raidBattle(a,target.squadId,target.runId);assertEquals(balance,final.myBalance)
            assertEquals(4, actions.state.value.receipt?.healed)
            File(env("EVIDENCE")).writeText(JSONObject().put("status","passed").put("runId",target.runId)
                .put("versionBefore",down.version).put("versionAfter",revived.version).put("automaticSignalRUpdate",true)
                .put("hpBefore",0).put("hpAfter",me.currentHp).put("remaining",me.rescuesRemaining)
                .put("charged",actions.state.value.receipt!!.charged).put("balanceAfter",balance).put("sentRequests",sends)
                .put("oldSelectionRejectedWithoutCharge",true).toString(2))
        }finally{actions.clear();old.clear();monitor.close();scope.cancel()}
    }
}
