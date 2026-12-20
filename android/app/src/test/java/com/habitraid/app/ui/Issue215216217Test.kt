package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.IOException
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class Issue215216217Test {
    private val now = raidInstant("2026-12-19T15:59:59Z")!!
    private val target = BattleTarget("s", "r")
    private fun snapshot(version: Int = 0) = RaidBattleSnapshot("r",version,"active","2026-12-20T08:00:00Z",null,
        RaidBattleBoss("Habits守护者",16,16,1), listOf(
            RaidBattleMember("me","本人",true,16,16,false,false,0,0,1,null),
            RaidBattleMember("other","队友",false,10,16,false,false,0,0,1,null)),0,5,RaidCosts(1,1,1,1),
        RaidBattleActions(true,true,true,false),"2026-12-19T16:00:00Z",RaidBattleRisk(1,2,0,2),emptyList(),"2026-12-19T15:59:59Z")
    private fun receipt(p: PendingRaidAction) = RaidActionReceipt("action",p.runId,p.input.requestId,p.input.kind,
        1,4,if(p.input.kind=="attack")5 else 0,11,5,p.input.expectedVersion+1,p.input.targetMembershipId,
        if(p.input.kind=="defense")4 else null,if(p.input.kind=="support")5 else null)
    private class Store : RaidActionStore {
        val entries = mutableMapOf<Pair<String,String>,PendingRaidAction>()
        var failWrite = false; var failRead = false
        override fun read(account: String, runId: String): PendingRaidAction? {
            if(failRead)throw IOException(); return entries[account to runId]
        }
        override fun write(account: String,pending: PendingRaidAction) { if(failWrite)throw IOException();entries[account to pending.runId]=pending }
        override fun clear(account: String,runId: String) { entries.remove(account to runId) }
    }
    private inner class Fixture {
        val scope = CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        var battle = RaidBattleState(target,snapshot(),RaidConnectionStatus.Live,serverNowMillis=now)
        var post: suspend (PendingRaidAction)->RaidActionReceipt = { receipt(it) }
        val store = Store(); val sent = mutableListOf<PendingRaidAction>();var refreshes=0
        val controller = RaidActionController(scope,{battle},{sent+=it;post(it)},{refreshes++},{},store)
        init {controller.attach("a",target)}
        fun select(kind:String="attack",id:String?=null) {controller.select(kind);if(id!=null)controller.chooseTarget(id)}
        fun close()=scope.cancel()
    }
    @Test fun tappingTargetsIgnoresCancelledSwitchedAndRepeatedCastsEvenWithoutANight() {
        val f = Fixture()
        try {
            f.battle = f.battle.copy(snapshot = snapshot().copy(nextMidnight = null, myRisk = null))
            f.select()
            val cancelled = checkNotNull(f.controller.state.value.draft)
            f.controller.dismiss()
            f.controller.cast(cancelled, null)
            f.select()
            val attack = checkNotNull(f.controller.state.value.draft)
            f.controller.cast(attack, "me")
            f.select("defense")
            val defense = checkNotNull(f.controller.state.value.draft)
            f.controller.cast(attack, null)
            f.controller.cast(defense, null)
            f.controller.cast(defense, "unknown")
            assertTrue(f.sent.isEmpty())
            f.controller.cast(defense, "me")
            f.controller.cast(defense, "me")
            assertEquals("defense", f.sent.single().input.kind)
            assertEquals("me", f.sent.single().input.targetMembershipId)
        } finally { f.close() }
    }
    @Test fun threeActionsReturnDistinctFeedbackWithFrozenVersionAndTarget() {
        for(kind in listOf("attack","defense","support")) {
            val f=Fixture()
            try {
                f.select(kind,if(kind=="attack")null else if(kind=="defense")"me" else "other")
                f.controller.confirm()
                assertEquals(RaidActionStage.Success,f.controller.state.value.stage)
                assertEquals(0,f.sent.single().input.expectedVersion)
                assertEquals(kind,f.sent.single().input.kind)
                assertTrue(f.controller.state.value.message!!.contains(when(kind){"attack"->"伤害";"defense"->"护盾";else->"生命"}))
                assertTrue(f.store.entries.isEmpty());assertEquals(1,f.refreshes)
            }finally{f.close()}
        }
    }
    @Test fun waitingBlocksDoubleSubmitAndNewSelection() {
        val f=Fixture();val gate=CompletableDeferred<RaidActionReceipt>()
        try {
            f.post={gate.await()};f.select();f.controller.confirm();f.controller.confirm();f.controller.select("support")
            assertEquals(1,f.sent.size);assertEquals(RaidActionStage.Waiting,f.controller.state.value.stage)
            gate.complete(receipt(f.sent.single()));assertEquals(RaidActionStage.Success,f.controller.state.value.stage)
        }finally{f.close()}
    }
    @Test fun responseLostRetryPreservesEntireRequestAndDoesNotOptimisticallyChangeHpOrBalance() {
        val f=Fixture()
        try {
            f.post={throw IOException()};f.select();f.controller.confirm()
            assertEquals(RaidActionStage.Unknown,f.controller.state.value.stage)
            assertEquals(5L,f.battle.snapshot!!.myBalance);assertEquals(16,f.battle.snapshot!!.boss.currentHp)
            val pending=f.sent.single();f.controller.select("defense");assertEquals(1,f.sent.size)
            f.post={receipt(it)};f.controller.retry()
            assertEquals(pending,f.sent.last());assertEquals(RaidActionStage.Success,f.controller.state.value.stage)
        }finally{f.close()}
    }
    @Test fun unknownRequestSurvivesSceneExitAndControllerRecreationAndIsAccountScoped() {
        val f=Fixture()
        try {
            f.post={throw IOException()};f.select("support","other");f.controller.confirm()
            val pending=f.sent.single();f.controller.clear();f.controller.attach("b",target)
            assertEquals(RaidActionStage.Idle,f.controller.state.value.stage)
            val recreated=RaidActionController(f.scope,{f.battle},{receipt(it)},{},{},f.store)
            recreated.attach("a",target)
            assertEquals(pending,recreated.state.value.pending)
            recreated.retry();assertEquals(RaidActionStage.Success,recreated.state.value.stage)
        }finally{f.close()}
    }
    @Test fun changedVersionRequiresNewSelectionWithoutPostingOrReplacingTarget() {
        val f=Fixture()
        try {f.select("support","other");f.battle=f.battle.copy(snapshot=snapshot(1));f.controller.confirm()
            assertEquals(RaidActionStage.Stale,f.controller.state.value.stage);assertTrue(f.sent.isEmpty())
            f.controller.dismiss();f.controller.select("attack",displayedVersion=0,displayedRunId="r")
            assertEquals(RaidActionStage.Stale,f.controller.state.value.stage);assertTrue(f.sent.isEmpty())
        }finally{f.close()}
    }
    @Test fun serverRejectionsClearPendingAndNeverAutomaticallyResubmit() {
        for((code,stage) in listOf("raid_version_stale" to RaidActionStage.Stale,"insufficient_action_points" to RaidActionStage.Insufficient,"raid_ended" to RaidActionStage.Ended)) {
            val f=Fixture()
            try {f.post={throw ApiFailure(409,code)};f.select();f.controller.confirm();f.controller.retry()
                assertEquals(stage,f.controller.state.value.stage);assertEquals(1,f.sent.size);assertTrue(f.store.entries.isEmpty())
            }finally{f.close()}
        }
    }
    @Test fun storageFailuresCannotSendUnsafeNewRequest() {
        val f=Fixture()
        try {f.store.failWrite=true;f.select();f.controller.confirm();assertTrue(f.sent.isEmpty())
            f.controller.clear();f.store.failRead=true;f.controller.attach("a",target);f.select();f.controller.confirm()
            assertTrue(f.controller.state.value.submissionBlocked);assertTrue(f.sent.isEmpty())
        }finally{f.close()}
    }
    @Test fun lateReceiptAfterAccountChangeDoesNotSetSuccessOrClearOriginalPending()=runBlocking {
        val f=Fixture();val gate=CompletableDeferred<RaidActionReceipt>()
        try {f.post={withContext(NonCancellable){gate.await()}};f.select();f.controller.confirm()
            val pending=f.sent.single();f.controller.attach("b",target);gate.complete(receipt(pending));delay(10)
            assertEquals(RaidActionStage.Idle,f.controller.state.value.stage);assertNotNull(f.store.read("a","r"))
        }finally{f.close()}
    }
    @Test fun endedOrOfflineOrEmptyBalanceAndIllegalTargetsAreDisabled() {
        val f=Fixture()
        try {
            assertNotNull(raidActionDisabled(f.battle.copy(connection=RaidConnectionStatus.Recovering),"attack"))
            assertNotNull(raidActionDisabled(f.battle.copy(snapshot=snapshot().copy(phase="completed")),"attack"))
            assertEquals("行动点不足",raidActionDisabled(f.battle.copy(snapshot=snapshot().copy(myBalance=0)),"attack"))
            assertEquals(listOf("other"),raidActionTargets(snapshot(),"support").map{it.membershipId})
            f.select("support","me");f.controller.confirm();assertTrue(f.sent.isEmpty())
        }finally{f.close()}
    }
    @Test fun countdownUsesServerAnchorAndEndedStateStopsDisplay() {
        assertEquals("00:00:01",raidCountdown("2026-12-19T16:00:00Z",now))
        assertEquals("等待服务端结算",raidCountdown("2026-12-19T16:00:00Z",now+1000))
        assertEquals("已结束",raidCountdown("2026-12-19T16:00:00Z",now+1000,true))
        assertEquals("正在校时",raidCountdown("2026-12-19T16:00:00Z",null))
    }
    @Test fun midnightZeroOnlyQueriesAndNeverDeductsHpLocally()=runBlocking {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);var elapsed=0L;var reads=0
        val transport=object:RaidLiveTransport{override suspend fun connect(token:String,runId:String,changed:(RaidChanged)->Unit,closed:()->Unit)=RaidLiveConnection{}}
        val monitor=RaidBattleMonitor(scope,{reads++;snapshot()},{"t"},transport,{},pollMillis=10000,elapsedMillis={elapsed},tickMillis=5)
        try {
            monitor.open(target);delay(15);val before=reads;elapsed=1500;delay(20)
            assertTrue(reads>before);assertEquals(16,monitor.state.value.snapshot!!.members.first().currentHp)
            val after=reads;delay(20);assertEquals(after,reads)
        }finally{scope.cancel()}
    }
    @Test fun dailyReportsDeduplicateAndKeepBeijingBusinessDate() {
        val night=RaidBattleEvent("night","2026-12-19T16:00:00Z",2,null,null,null,"2026-12-19",listOf(RaidNightMember("me",16,14)))
        val s=snapshot().copy(recentEvents=listOf(night,night))
        assertEquals(1,raidNightReports(s).size);assertEquals("2026-12-19",raidNightReports(s).single().businessDate)
        assertEquals(14,raidNightReports(s).single().team.single().hpAfter)
    }
    @Test fun reconnectAcrossMidnightUsesNewDateAndHpWithoutReplayingDuplicateReports()=runBlocking {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        var current=snapshot()
        val transport=object:RaidLiveTransport{override suspend fun connect(token:String,runId:String,changed:(RaidChanged)->Unit,closed:()->Unit)=RaidLiveConnection{}}
        val monitor=RaidBattleMonitor(scope,{current},{"t"},transport,{})
        try {
            monitor.open(target);delay(5);monitor.pause()
            val event=RaidBattleEvent("night","2026-12-19T16:00:00Z",2,null,null,null,"2026-12-19",listOf(RaidNightMember("me",16,14)))
            current=snapshot(2).copy(serverTime="2026-12-19T16:00:02Z",members=snapshot().members.map{if(it.isMe)it.copy(currentHp=14)else it},recentEvents=listOf(event,event))
            monitor.resume();delay(10)
            val restored=monitor.state.value.snapshot!!
            assertEquals(14,restored.members.first().currentHp)
            assertEquals("2026-12-19",raidNightReports(restored).single().businessDate)
            monitor.refresh();delay(5);assertEquals(1,raidNightReports(monitor.state.value.snapshot!!).size)
            monitor.close();assertNull(monitor.state.value.snapshot)
        }finally{scope.cancel()}
    }
    @Test fun mismatchedReceiptStaysUnknownAndRetainsRecoverableRequest() {
        val f=Fixture()
        try {f.post={receipt(it).copy(requestId="foreign")};f.select();f.controller.confirm()
            assertEquals(RaidActionStage.Unknown,f.controller.state.value.stage);assertNotNull(f.store.read("a","r"))
        }finally{f.close()}
    }
    @Test fun missingServerClockNeverEnablesActionsBasedOnPhoneTime() {
        val f=Fixture()
        try {assertEquals("正在校准服务端时间",raidActionDisabled(f.battle.copy(serverNowMillis=null),"attack"))
            assertEquals("已到截止时间，等待服务端结算",raidActionDisabled(f.battle.copy(serverNowMillis=raidInstant(snapshot().endsAt)!!),"attack"))
        }finally{f.close()}
    }
}
