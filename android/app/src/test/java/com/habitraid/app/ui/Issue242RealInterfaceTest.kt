package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.File
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class Issue242RealInterfaceTest {
    @Test fun reportProfileHallAndFreshPreparationNeverReenterOldBattle()=runBlocking {
        assumeTrue(System.getenv("HABITRAID_PAGE_ACCEPTANCE")=="1")
        fun env(key:String)=requireNotNull(System.getenv("HABITRAID_PAGE_"+key))
        val repo=ServerRepository(env("BASE"));val scope=CoroutineScope(coroutineContext+SupervisorJob())
        val model=HomeViewModel(repository=repo,habits=repo,testScope=scope)
        suspend fun await(test:()->Boolean)=withTimeout(20_000){while(!test())delay(10)}
        try {
            model.login(env("LEADER"),"ValidPass123");await{model.state.value.email==env("LEADER") && !model.state.value.busy}
            for((run,reason) in listOf(env("WIPE") to "Wipe",env("TIMEOUT") to "Timeout",env("ZERO") to "Victory",env("RUN") to "Victory")) {
                model.openRaidReport(run);await{model.raidReport.value.stage==RaidReportStage.Completed}
                assertEquals(reason,model.raidReport.value.report!!.reason)
                if(run==env("ZERO"))assertTrue(raidReportSections(model.raidReport.value)[1].lines.any{it.contains("本人无贡献")})
            }
            val original=model.raidReport.value.report!!
            model.leaveRaidReportForProfile();await{model.profileInventory.value.snapshot!=null && !model.profileInventory.value.loading}
            assertNull(model.raidReport.value.runId);assertNull(model.squadPanel.value.raid.battleTarget);assertEquals(2,model.state.value.showcase!!.level)
            model.openRaidReport(env("RUN"));await{model.raidReport.value.stage==RaidReportStage.Completed}
            model.leaveRaidReportForHall();await{!model.squadPanel.value.busy && model.squadPanel.value.page.items.isNotEmpty()}
            assertNull(model.raidReport.value.runId);assertNull(model.battle.value.snapshot)
            model.openRaidHall(env("SQUAD"));await{model.squadPanel.value.selected!=null && !model.squadPanel.value.busy}
            assertEquals("completed",model.squadPanel.value.lobby!!.phase);assertTrue(model.squadPanel.value.lobby!!.canCreate)
            assertNull(model.squadPanel.value.raid.battleTarget);assertFalse(model.squadPanel.value.raid.open);assertNull(model.raidReport.value.runId)
            delay(100);assertNull(model.battle.value.snapshot)
            model.openRaidFromLobby(env("SQUAD"),createNew=true)
            await{!model.squadPanel.value.busy && model.squadPanel.value.raid.open}
            assertNull(model.squadPanel.value.raid.saved);assertNull(model.squadPanel.value.raid.battleTarget)
            model.saveRaidPreparation();await{model.squadPanel.value.raid.saved!=null && !model.squadPanel.value.raid.busy}
            val saved=model.squadPanel.value.raid.saved!!;assertNotEquals(env("OLDPREP"),saved.preparationId);assertEquals(0,saved.readyCount)
            assertTrue(saved.members.all{it.participating==null});assertNull(model.squadPanel.value.raid.battleTarget)
            model.openRaidReport(env("RUN"));await{model.raidReport.value.stage==RaidReportStage.Completed};assertEquals(original,model.raidReport.value.report)
            File(env("EVIDENCE")).writeText(JSONObject().put("status","passed").put("runId",original.runId)
                .put("profileLevel",2).put("newPreparationId",saved.preparationId).put("readyCount",saved.readyCount)
                .put("oldBattleNotReopened",true).put("historicalReportUnchanged",true).put("threeReasonsAndNoReward",true).toString(2))
        }finally{model.onBackground();model.closeRaidReport();scope.cancel()}
    }
}
