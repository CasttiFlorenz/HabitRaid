package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.File
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class Issue239RealInterfaceTest {
    @Test fun endedBattleAndPersistedNotificationOpenSameReportAcrossLogin()=runBlocking {
        assumeTrue(System.getenv("HABITRAID_REPORT_ACCEPTANCE")=="1")
        fun env(key:String)=requireNotNull(System.getenv("HABITRAID_REPORT_"+key))
        val repo=ServerRepository(env("BASE"));val store=MemoryRaidReportNoticeStore()
        val scope=CoroutineScope(coroutineContext+SupervisorJob());var reads=0
        val tracked=object:RaidReportRepository {
            override suspend fun raidReport(token:String,runId:String):RaidReport {reads++;return repo.raidReport(token,runId)}
            override suspend fun raidReportNotices(token:String)=repo.raidReportNotices(token)
            override suspend fun acknowledgeRaidReport(token:String,notificationId:String)=repo.acknowledgeRaidReport(token,notificationId)
        }
        val model=HomeViewModel(repository=repo,habits=repo,testScope=scope,reportRepository=tracked,reportNoticeStore=store)
        suspend fun await(test:()->Boolean)=withTimeout(35_000){while(!test())delay(10)}
        suspend fun login(role:String) {model.login(env(role),"ValidPass123");await{model.state.value.email==env(role) && !model.state.value.busy}}
        try {
            login("LEADER");model.openRaidFromLobby(env("SQUAD"))
            await{model.raidReport.value.stage==RaidReportStage.Settling}
            assertEquals(env("RUN"),model.raidReport.value.runId);assertNull(model.raidReport.value.report!!.reward)
            assertNull(model.squadPanel.value.raid.battleTarget)
            File(env("PENDING")).writeText("settling")
            // Completing the live run returns its leader to configuration; history holds the result.
            await{model.squadPanel.value.lobby?.phase=="completed" && model.squadPanel.value.raid.open}
            assertNull(model.raidReport.value.runId);assertNull(model.squadPanel.value.raid.battleTarget)
            model.openRaidReport(env("RUN"))
            await{model.raidReport.value.stage==RaidReportStage.Completed}
            val first=model.raidReport.value.report!!;assertEquals("Victory",first.reason)
            assertEquals(12L,first.myContribution);assertEquals(9L,first.reward!!.experience.amount)
            model.refreshRaidReportNotices();await{model.raidReportInbox.value.notices.any{it.runId==env("RUN")} && !model.raidReportInbox.value.loading}
            val notice=model.raidReportInbox.value.notices.single{it.runId==env("RUN")}
            model.openRaidReport(notice.runId);model.openRaidReport(notice.runId);delay(50)
            assertEquals(first,model.raidReport.value.report)
            model.closeRaidReport();assertNull(model.raidReport.value.runId)
            model.openRaidReport(notice.runId);await{model.raidReport.value.stage==RaidReportStage.Completed}
            assertEquals(first,model.raidReport.value.report)
            model.signOut();await{model.state.value.email==null};assertNull(model.raidReport.value.report)
            login("LEADER");await{!model.raidReportInbox.value.loading}
            assertTrue(model.raidReportInbox.value.notices.any{it.notificationId==notice.notificationId})
            model.openRaidReport(notice.runId);await{model.raidReport.value.stage==RaidReportStage.Completed};assertEquals(first,model.raidReport.value.report)
            model.signOut();await{model.state.value.email==null};login("MEMBER")
            assertNull(model.raidReport.value.report);model.openRaidFromLobby(env("SQUAD"))
            await{model.squadPanel.value.lobby?.phase=="completed" && !model.squadPanel.value.busy}
            assertNull(model.raidReport.value.runId);assertNull(model.squadPanel.value.raid.battleTarget)
            model.openRaidReport(first.runId)
            await{model.raidReport.value.stage==RaidReportStage.Completed}
            val spectator=model.raidReport.value.report!!;assertEquals(first.runId,spectator.runId);assertEquals(0,spectator.myFinalHp)
            assertEquals(1L,spectator.myContribution);assertEquals(0L,spectator.reward!!.experience.amount)
            for((run,reason) in listOf(env("WIPE") to "Wipe",env("TIMEOUT") to "Timeout")) {
                model.openRaidReport(run);await{model.raidReport.value.stage==RaidReportStage.Completed}
                assertEquals(reason,model.raidReport.value.report!!.reason);assertEquals(0L,model.raidReport.value.report!!.reward!!.experience.amount)
            }
            model.signOut();await{model.state.value.email==null};login("OUTSIDER");await{!model.raidReportInbox.value.loading}
            assertTrue(model.raidReportInbox.value.notices.isEmpty());assertNull(model.raidReport.value.report)
            model.openRaidReport(first.runId);await{model.raidReport.value.stage==RaidReportStage.Denied};assertNull(model.raidReport.value.report)
            File(env("EVIDENCE")).writeText(JSONObject().put("status","passed").put("runId",first.runId)
                .put("settlingToCompleted",true).put("sameReportAcrossEntrancesAndLogin",true).put("spectatorFinalHp",spectator.myFinalHp)
                .put("threeReasons",true).put("accountIsolation",true).put("reportReads",reads).toString(2))
        }finally{model.onBackground();model.closeRaidReport();scope.cancel()}
    }
}
