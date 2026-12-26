package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.File
import java.io.IOException
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class Issue241RealInterfaceTest {
    @Test fun settlementRefreshFailureRetryAndReopenKeepAuthoritativeGrowthAndInventory()=runBlocking {
        assumeTrue(System.getenv("HABITRAID_PROFILE_ACCEPTANCE")=="1")
        fun env(key:String)=requireNotNull(System.getenv("HABITRAID_PROFILE_"+key))
        val repo=ServerRepository(env("BASE"));val scope=CoroutineScope(coroutineContext+SupervisorJob())
        var failProfile=false;var reads=0
        val auth=object:AuthRepository by repo {
            override suspend fun profileShowcase(accessToken:String):ProfileShowcase {
                reads++;if(failProfile)throw IOException("Injected profile-only read failure")
                return repo.profileShowcase(accessToken)
            }
        }
        val model=HomeViewModel(repository=auth,habits=repo,testScope=scope,squadRepository=repo,planRepository=repo,
            raidRepository=repo,continuityRepository=repo,battleRepository=repo,actionRepository=repo,reportRepository=repo,inventoryRepository=repo)
        val records=JSONArray()
        fun record(label:String) {
            val data=model.profileInventory.value.snapshot!!
            records.put(JSONObject().put("stage",label).put("level",data.profile.level).put("experience",data.profile.experience)
                .put("frame",data.profile.frame.resource).put("medals",JSONArray(data.profile.medals.map{it.resource}))
                .put("items",JSONArray(data.items.map{JSONObject().put("id",it.id).put("equipped",it.equipped).put("sources",JSONArray(it.sourceRaidRunIds))})))
        }
        suspend fun await(test:()->Boolean)=withTimeout(35_000){while(!test())delay(10)}
        suspend fun login(role:String){model.login(env(role),"ValidPass123");await{model.state.value.email==env(role) && !model.state.value.busy}}
        try {
            login("LEADER");model.refreshProfile();await{model.profileInventory.value.snapshot!=null && !model.profileInventory.value.loading}
            val before=model.profileInventory.value.snapshot!!;assertEquals(1,before.profile.level);assertEquals(0L,before.profile.experience)
            assertEquals(setOf("first","tide"),before.items.map{it.id}.toSet());record("before-settlement")
            // Keep the report open from history. A live battle returns to the lobby on completion.
            failProfile=true;model.openRaidReport(env("RUN"));await{model.raidReport.value.stage==RaidReportStage.Settling}
            File(env("PENDING")).writeText("settling")
            await{model.raidReport.value.stage==RaidReportStage.Completed && model.profileInventory.value.message!=null}
            val report=model.raidReport.value.report!!;assertEquals(9L,report.reward!!.experience.amount)
            assertEquals(before,model.profileInventory.value.snapshot);assertNotNull(model.raidReport.value.report);record("profile-read-failed-report-still-visible")
            failProfile=false;model.refreshProfileInventory();await{!model.profileInventory.value.loading && model.profileInventory.value.message==null}
            val after=model.profileInventory.value.snapshot!!;record("after-settlement-retry")
            assertEquals(1,after.profile.level);assertEquals(9L,after.profile.experience);assertEquals(after.profile,model.state.value.showcase)
            assertEquals(setOf("first","tide","leaf"),after.items.map{it.id}.toSet())
            assertTrue(after.items.single{it.id=="tide"}.equipped);assertFalse(after.items.single{it.id=="leaf"}.equipped)
            assertEquals(listOf(env("RUN")),after.items.single{it.id=="leaf"}.sourceRaidRunIds)
            assertEquals("frame_tide",after.profile.frame.resource);assertTrue(after.profile.medals.any{it.resource=="medal_first"})
            model.closeRaidReport();val previousReads=reads;model.openRaidReport(env("RUN"))
            await{model.raidReport.value.stage==RaidReportStage.Completed && reads>previousReads && !model.profileInventory.value.loading}
            assertEquals(after,model.profileInventory.value.snapshot);assertEquals(report,model.raidReport.value.report);record("reopened-report")
            model.signOut();await{model.state.value.email==null};login("OUTSIDER");assertNull(model.profileInventory.value.snapshot)
            model.refreshProfile();await{model.profileInventory.value.snapshot!=null && !model.profileInventory.value.loading}
            assertEquals(1,model.state.value.showcase!!.level);assertTrue(model.profileInventory.value.snapshot!!.items.isEmpty())
            File(env("EVIDENCE")).writeText(JSONObject().put("status","passed").put("runId",env("RUN"))
                .put("profileFailureDoesNotHideReport",true).put("reopenDoesNotAccumulate",true).put("accountIsolation",true).put("records",records).toString(2))
        }finally{model.onBackground();model.closeRaidReport();scope.cancel()}
    }
}
