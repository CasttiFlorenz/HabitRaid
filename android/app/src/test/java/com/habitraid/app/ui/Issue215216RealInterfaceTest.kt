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

class Issue215216RealInterfaceTest {
    @Test fun riskAndThreeActionsRecoverOriginalRequestExactlyOnce()=runBlocking {
        assumeTrue(System.getenv("HABITRAID_BATTLE_ACCEPTANCE")=="1")
        fun env(key:String)=requireNotNull(System.getenv("HABITRAID_RAID_"+key))
        val repo=ServerRepository(env("BASE"));val a=env("LEADER");val b=env("MEMBER")
        val target=BattleTarget(env("SQUAD"),env("RUN"))
        val scope=CoroutineScope(coroutineContext+SupervisorJob())
        var battle=RaidBattleState(target,connection=RaidConnectionStatus.Live)
        suspend fun sync() {val s=repo.raidBattle(a,target.squadId,target.runId);battle=battle.copy(snapshot=s,serverNowMillis=raidInstant(s.serverTime))}
        suspend fun await(test:()->Boolean)=withTimeout(15_000){while(!test())delay(5)}
        var pending:PendingRaidAction?=null
        val store=object:RaidActionStore{
            override fun read(account:String,runId:String)=pending
            override fun write(account:String,p:PendingRaidAction){pending=p}
            override fun clear(account:String,runId:String){pending=null}
        }
        var lose=true;val ids=mutableListOf<String>();val records=mutableListOf<Map<String,Any>>()
        val controller=RaidActionController(scope,{battle},{p->
            ids+=p.input.requestId
            val receipt=repo.raidAction(a,p.squadId,p.runId,p.input)
            if(lose){lose=false;throw IOException("Lost committed response")}
            receipt
        },{scope.launch{sync()}},{fail("Unexpected auth failure")},store)
        fun record(label:String){val s=battle.snapshot!!;records+=mapOf("stage" to label,"version" to s.version,
            "balance" to s.myBalance,"personalContribution" to s.challenge!!.myContribution,"contribution" to s.teamContribution,
            "hp" to s.members.map{it.currentHp},"stacks" to s.challenge!!.inspirationStacks,"attack" to s.challenge!!.expectedAttack)}
        suspend fun act(kind:String,id:String?=null){controller.select(kind);if(id!=null)controller.chooseTarget(id)
            val before=battle.snapshot!!.version;controller.confirm();await{controller.state.value.stage==RaidActionStage.Success}
            await{(battle.snapshot?.version?:-1)>before}}
        var success=false
        try {
            sync();assertNotNull(battle.snapshot!!.serverTime);assertNull(battle.snapshot!!.myRiskSummary)
            assertEquals(4,battle.snapshot!!.challenge!!.inspirationStacks)
            assertEquals(7,battle.snapshot!!.challenge!!.expectedAttack)
            assertEquals(3,battle.snapshot!!.myRisk!!.expectedDamage);record("before-check-in")
            val hp=battle.snapshot!!.members.map{it.currentHp}
            withContext(Dispatchers.IO){
                val body=JSONObject().put("requestId",UUID.randomUUID()).put("planVersion",env("PLAN").toInt()).put("count",1)
                val request=Request.Builder().url(env("BASE")+"api/v1/habits/"+env("HABIT")+"/check-ins")
                    .header("Authorization","Bearer $a").post(body.toString().toRequestBody("application/json".toMediaType())).build()
                OkHttpClient().newCall(request).execute().use{assertEquals(201,it.code)}
            }
            sync();assertEquals(3,battle.snapshot!!.myRisk!!.expectedDamage)
            assertEquals(5,battle.snapshot!!.challenge!!.inspirationStacks)
            assertEquals(8,battle.snapshot!!.challenge!!.expectedAttack)
            val originalContribution = battle.snapshot!!.teamContribution
            assertEquals(hp,battle.snapshot!!.members.map{it.currentHp});record("after-check-in-hp-unchanged")
            controller.attach("a",target);controller.select("attack");controller.confirm()
            await{controller.state.value.stage==RaidActionStage.Unknown};val original=pending!!;sync();record("committed-response-lost")
            assertEquals(originalContribution + 8, battle.snapshot!!.teamContribution)
            val teammate=battle.snapshot!!.members.single{!it.isMe}.membershipId
            repo.raidAction(b,target.squadId,target.runId,RaidActionInput(UUID.randomUUID().toString(),"defense",battle.snapshot!!.version,teammate))
            controller.retry();await{controller.state.value.stage==RaidActionStage.Success};await{battle.snapshot!!.version==2}
            assertEquals(original.input.requestId,ids.last());assertEquals(1,controller.state.value.receipt!!.version);assertEquals(4L,battle.snapshot!!.myBalance)
            record("original-request-recovered-latest-snapshot")
            val me=battle.snapshot!!.members.single{it.isMe}.membershipId
            act("defense",me);assertEquals(4,battle.snapshot!!.members.single{it.isMe}.shield);record("defense")
            act("support",teammate);assertEquals(15,battle.snapshot!!.members.single{!it.isMe}.currentHp);record("support")
            controller.select("attack");val before=battle.snapshot!!.myBalance
            repo.raidAction(b,target.squadId,target.runId,RaidActionInput(UUID.randomUUID().toString(),"attack",battle.snapshot!!.version,null))
            controller.confirm();await{controller.state.value.stage==RaidActionStage.Stale};await{battle.snapshot!!.version==5}
            assertEquals(before,battle.snapshot!!.myBalance);record("server-stale-rejected-without-debit")
            success=true
        } finally {
            scope.cancel()
            File(env("EVIDENCE")).writeText(JSONObject().put("status",if(success)"passed" else "failed")
                .put("records",org.json.JSONArray(records.map{JSONObject(it)})).put("sameOriginalRequestId",ids.size>=2&&ids[0]==ids[1]).toString(2))
        }
    }
}
