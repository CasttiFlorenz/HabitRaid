package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class Issue218219RealInterfaceTest {
    @Test fun earnedPointReturnsToOriginalRunWithFreshRiskAndOriginalRequestRecovery()=runBlocking {
        assumeTrue(System.getenv("HABITRAID_NIGHT_RETURN_ACCEPTANCE")=="1")
        fun env(key:String)=requireNotNull(System.getenv("HABITRAID_RAID_"+key))
        val repo=ServerRepository(env("BASE"));val a=env("LEADER");val b=env("MEMBER")
        val target=BattleTarget(env("SQUAD"),env("RUN"));val scope=CoroutineScope(coroutineContext+SupervisorJob())
        val before=repo.raidBattle(a,target.squadId,target.runId)
        assertEquals(0L,before.myBalance);assertNull(before.myRiskSummary)
        assertNull(before.challenge)
        assertTrue(before.boss.currentHp > 6)
        assertEquals(3,before.myRisk!!.expectedDamage)
        assertEquals(0,before.effects!!.inspirationStacks)
        assertEquals(5,before.effects!!.attack)
        val peer=repo.raidBattle(b,target.squadId,target.runId)
        assertEquals(1,peer.effects!!.inspirationStacks)
        assertEquals(3,peer.myRisk!!.expectedDamage)
        var restored:RaidBattleSnapshot?=null
        val returns=RaidCheckInReturnController(scope,{repo.raidBattle(a,it.squadId,it.runId)},{_,s->restored=s},{fail("Auth failed")})
        returns.begin("a",target,null)
        withContext(Dispatchers.IO){
            val payload=JSONObject().put("requestId",UUID.randomUUID()).put("planVersion",env("PLAN").toInt()).put("count",1)
            val request=Request.Builder().url(env("BASE")+"api/v1/habits/"+env("HABIT")+"/check-ins").header("Authorization","Bearer $a")
                .post(payload.toString().toRequestBody("application/json".toMediaType())).build()
            OkHttpClient().newCall(request).execute().use{assertEquals(201,it.code)}
        }
        suspend fun await(test:()->Boolean)=withTimeout(15_000){while(!test())delay(5)}
        returns.resume("a");await{restored!=null}
        val fresh=restored!!;assertEquals(target.runId,fresh.runId);assertEquals(1L,fresh.myBalance)
        assertEquals(3,fresh.myRisk!!.expectedDamage)
        assertEquals(1,fresh.effects!!.inspirationStacks)
        assertEquals(6,fresh.effects!!.attack)
        assertEquals(before.members.map{it.currentHp},fresh.members.map{it.currentHp})
        var lose=true;val ids=mutableListOf<String>()
        val state=RaidBattleState(target,fresh,RaidConnectionStatus.Live,serverNowMillis=raidInstant(fresh.serverTime))
        val actions=RaidActionController(scope,{state},{pending->ids+=pending.input.requestId
            val receipt=repo.raidAction(a,pending.squadId,pending.runId,pending.input)
            if(lose){lose=false;throw IOException("lost receipt")};receipt},{},{fail("Auth failed")})
        try {
            actions.attach("a",target);actions.select("attack",fresh.version,fresh.runId);actions.confirm()
            await{actions.state.value.stage==RaidActionStage.Unknown};actions.retry()
            await{actions.state.value.stage==RaidActionStage.Success};assertEquals(ids.first(),ids.last())
            val final=repo.raidBattle(a,target.squadId,target.runId);assertEquals(0L,final.myBalance);assertEquals(1,final.version)
            assertEquals(fresh.teamContribution + 6,final.teamContribution)
            assertEquals(fresh.boss.currentHp - 6,final.boss.currentHp)
            File(env("EVIDENCE")).writeText(JSONObject().put("status","passed").put("runId",target.runId).put("beforeBalance",0)
                .put("afterCheckInBalance",fresh.myBalance).put("afterActionBalance",final.myBalance).put("sameOriginalRequest",ids.first()==ids.last())
                .put("attackBefore",before.effects!!.attack).put("attackAfter",fresh.effects!!.attack)
                .put("riskBefore",before.myRisk!!.expectedDamage).put("riskAfter",fresh.myRisk!!.expectedDamage).put("hpUnchangedByCheckIn",true).toString(2))
        }finally{returns.clear();actions.clear();scope.cancel()}
    }
}
