package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.IOException
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Issue239Test {
    private fun report(phase:String="completed",run:String="r")=RaidReport(run,phase,"Victory","2026-12-19T05:00:00Z",0,13,1,0,
        if(phase=="completed")RaidReportReward(RaidReportExperience(10,0,10,1,2),emptyList(),null)else null)
    private val notice=RaidReportNotice("n","r")
    private suspend fun await(test:()->Boolean)=withTimeout(2000){while(!test())delay(1)}
    @Test fun settlingPollsThenCompletesWithoutInventingRewards()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob());var reads=0
        val c=RaidReportController(scope,{reads++;report(if(reads==1)"settling" else "completed")},{},25)
        try{c.attach("a");c.open("r");await{c.state.value.stage==RaidReportStage.Settling};assertNull(c.state.value.report!!.reward)
            await{c.state.value.stage==RaidReportStage.Completed};val count=reads;delay(60);assertEquals(count,reads)
        }finally{scope.cancel()}
    }
    @Test fun twoEntrancesAndRepeatedNoticeOpenOneReport()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob());var reads=0
        val c=RaidReportController(scope,{reads++;report()},{})
        try{c.attach("a");c.open("r");c.open(notice.runId);await{c.state.value.stage==RaidReportStage.Completed};c.open(notice.runId);delay(10);assertEquals(1,reads)}finally{scope.cancel()}
    }
    @Test fun leavingCancelsPollingAndLateResponseCannotReopen()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob());val gate=CompletableDeferred<RaidReport>()
        val c=RaidReportController(scope,{withContext(NonCancellable){gate.await()}},{},10)
        try{c.attach("a");c.open("r");yield();c.close();gate.complete(report("settling"));delay(30)
            assertEquals(RaidReportStage.Closed,c.state.value.stage)
        }finally{scope.cancel()}
    }
    @Test fun backgroundStopsPollingAndForegroundResumes()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob());var reads=0
        val c=RaidReportController(scope,{reads++;report("settling")},{},15)
        try{c.attach("a");c.open("r");await{reads>0};c.pause();val count=reads;delay(45);assertEquals(count,reads)
            c.resume();await{reads>count}
        }finally{scope.cancel()}
    }
    @Test fun accountSwitchDropsPreviousReportAndLateResponse()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob());val gate=CompletableDeferred<RaidReport>()
        val c=RaidReportController(scope,{withContext(NonCancellable){gate.await()}},{})
        try{c.attach("a");c.open("r");yield();c.attach("b");gate.complete(report());delay(10)
            assertNull(c.state.value.report);assertNull(c.state.value.runId)
        }finally{scope.cancel()}
    }
    @Test fun failedReadIsNotZeroRewardAndCanRetry()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob());var online=false
        val c=RaidReportController(scope,{if(!online)throw IOException();report()},{},10)
        try{c.attach("a");c.open("r");await{c.state.value.stage==RaidReportStage.Failed};assertNull(c.state.value.report)
            online=true;c.refresh();await{c.state.value.stage==RaidReportStage.Completed}
        }finally{scope.cancel()}
    }
    @Test fun deniedAndNotEndedStopAutomaticQueries()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob())
        try{for((error,stage) in listOf(ApiFailure(404,"raid_run_not_found") to RaidReportStage.Denied,ApiFailure(409,"raid_not_ended") to RaidReportStage.NotEnded)){
            var reads=0;val c=RaidReportController(scope,{reads++;throw error},{},10)
            c.attach("a");c.open("r");await{c.state.value.stage==stage};delay(30);assertEquals(1,reads);assertNull(c.state.value.report);c.close()
        }}finally{scope.cancel()}
    }
    @Test fun wrongRunIsRejectedAndUnauthorizedClearsReport()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob());var auth=false;var lost=0
        val c=RaidReportController(scope,{if(auth)throw ApiFailure(401);report(run="other")},{lost++})
        try{c.attach("a");c.open("r");await{c.state.value.stage==RaidReportStage.Failed};assertNull(c.state.value.report)
            auth=true;c.refresh();await{lost==1};assertNull(c.state.value.runId)
        }finally{scope.cancel()}
    }
    @Test fun notificationsPersistBeforeAckAndDeduplicateAcrossRelogin()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob());val store=MemoryRaidReportNoticeStore();var ack=0
        val c=RaidReportInboxController(scope,store,{listOf(notice,notice)},{assertEquals(listOf(notice),store.read("a"));ack++},{})
        try{c.attach("a");await{ack==1 && !c.state.value.loading};assertEquals(1,c.state.value.notices.size)
            c.attach(null);c.attach("a");await{ack==2 && !c.state.value.loading};assertEquals(listOf(notice),c.state.value.notices)
        }finally{scope.cancel()}
    }
    @Test fun acknowledgedNotificationRemainsAvailableWhenServerInboxIsEmpty()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob());val store=MemoryRaidReportNoticeStore();store.write("a",listOf(notice))
        val c=RaidReportInboxController(scope,store,{emptyList()},{fail("Unexpected ack")},{})
        try{c.attach("a");await{!c.state.value.loading};assertEquals(listOf(notice),c.state.value.notices)
            c.attach("b");await{!c.state.value.loading};assertTrue(c.state.value.notices.isEmpty())
        }finally{scope.cancel()}
    }
    @Test fun storageFailureNeverAcknowledgesAndAckFailureKeepsEntry()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob());var acks=0
        val broken=object:RaidReportNoticeStore{override fun read(owner:String)=emptyList<RaidReportNotice>();override fun write(owner:String,notices:List<RaidReportNotice>){throw IOException()}}
        val c=RaidReportInboxController(scope,broken,{listOf(notice)},{acks++},{})
        val saved=MemoryRaidReportNoticeStore();val d=RaidReportInboxController(scope,saved,{listOf(notice)},{throw IOException()},{})
        try{c.attach("a");await{c.state.value.message!=null};assertEquals(0,acks)
            d.attach("a");await{d.state.value.message!=null};assertEquals(listOf(notice),saved.read("a"));assertEquals(1,d.state.value.notices.size)
        }finally{scope.cancel()}
    }
    @Test fun oldAccountInboxResponseCannotPersistOrDisplay()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob());val gate=CompletableDeferred<List<RaidReportNotice>>();val store=MemoryRaidReportNoticeStore()
        val c=RaidReportInboxController(scope,store,{withContext(NonCancellable){gate.await()}},{fail("Old response ack")},{})
        try{c.attach("a");yield();c.attach(null);gate.complete(listOf(notice));delay(10)
            assertTrue(c.state.value.notices.isEmpty());assertTrue(store.read("a").isEmpty())
        }finally{scope.cancel()}
    }
    @Test fun reportParserKeepsUnknownFinalHpAndNoRewardLevelNulls() {
        val raw="""{"runId":"r","phase":"completed","reason":"Wipe","endedAtUtc":"2026-12-19T05:00:00Z","finalBossHp":6,"teamContribution":3,"myContribution":3,"myFinalHp":null,"reward":{"experience":{"amount":0},"items":[],"noRewardReason":"raid_wipe"}}"""
        val parsed=parseRaidReport(raw);assertNull(parsed.myFinalHp);assertNull(parsed.reward!!.experience.levelBefore)
        assertEquals("全队倒地",raidReportReason(parsed.reason));assertEquals("时间耗尽",raidReportReason("Timeout"));assertEquals("胜利",raidReportReason("Victory"))
        val settling=JSONObject(raw).put("phase","settling");assertNull(parseRaidReport(settling.toString()).reward)
    }
    @Test fun parserRejectsUnknownPhasesAndNotificationTargets() {
        assertTrue(runCatching{parseRaidReport("""{"phase":"unknown"}""")}.isFailure)
        assertTrue(runCatching{parseRaidReportNotices("""[{"notificationId":"n","runId":"r","target":"other"}]""")}.isFailure)
    }
}
