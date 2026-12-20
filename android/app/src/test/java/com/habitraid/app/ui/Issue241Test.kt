package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.IOException
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class Issue241Test {
    private fun snapshot(level:Int=2)=ProfileInventorySnapshot(ProfileShowcase("a",level=level,experience=if(level==1)0 else 10),
        if(level==1)emptyList()else listOf(OwnedProfileItem("leaf","avatarFrame","新叶","frame_leaf",false,listOf("run"))))
    private suspend fun await(test:()->Boolean)=withTimeout(2000){while(!test())delay(1)}
    @Test fun onlyOwnedFramesCanBeEquippedAndUnequipped() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        var data = snapshot()
        val writes = mutableListOf<String?>()
        val controller = ProfileInventoryController(scope, { data }, {}, {})
        val update: suspend (String?) -> Unit = { id ->
            writes += id
            data = data.copy(items = data.items.map { it.copy(equipped = it.id == id) })
        }
        try {
            controller.attach("a")
            controller.refresh()
            await { !controller.state.value.loading }
            controller.equip("unknown", update)
            controller.equip(null, update)
            assertTrue(writes.isEmpty())
            controller.equip("leaf", update)
            controller.equip("leaf", update)
            await { !controller.state.value.loading }
            assertTrue(controller.state.value.snapshot!!.items.single().equipped)
            controller.equip(null, update)
            await { !controller.state.value.loading }
            assertFalse(controller.state.value.snapshot!!.items.single().equipped)
            assertEquals(listOf("leaf", null), writes)
        } finally { scope.cancel() }
    }

    @Test fun frameWriteFailureKeepsPreviousSnapshotAndAccountChangeCancelsReadback() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val gate = CompletableDeferred<Unit>()
        var applied = 0
        val controller = ProfileInventoryController(scope, { snapshot() }, { applied++ }, {})
        try {
            controller.attach("a")
            controller.refresh()
            await { !controller.state.value.loading }
            controller.equip("leaf") { throw ApiFailure(403, "avatar_frame_not_owned") }
            await { controller.state.value.message != null }
            assertEquals(snapshot(), controller.state.value.snapshot)
            controller.equip("leaf") { withContext(NonCancellable) { gate.await() } }
            yield()
            controller.refresh()
            assertTrue(controller.state.value.changingFrame)
            controller.attach("b")
            gate.complete(Unit)
            yield()
            assertNull(controller.state.value.snapshot)
            assertEquals(1, applied)
        } finally { gate.complete(Unit); scope.cancel() }
    }

    @Test fun serverSnapshotReplacesGrowthAndInventoryWithoutLocalAddition()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob());var data=snapshot(1);var applied:ProfileShowcase?=null
        val c=ProfileInventoryController(scope,{data},{applied=it},{})
        try{c.attach("a");c.refresh();await{!c.state.value.loading};assertEquals(1,applied!!.level)
            data=snapshot();c.refresh();await{!c.state.value.loading};assertEquals(10L,applied!!.experience);assertEquals(1,c.state.value.snapshot!!.items.size)
            c.refresh();await{!c.state.value.loading};assertEquals(10L,applied!!.experience);assertEquals(snapshot(),c.state.value.snapshot)
        }finally{scope.cancel()}
    }
    @Test fun profileFailureRetainsLastSnapshotAndRetryUsesServerValues()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob());var fail=false
        val c=ProfileInventoryController(scope,{if(fail)throw IOException();snapshot()},{},{})
        try{c.attach("a");c.refresh();await{!c.state.value.loading};fail=true;c.refresh();await{c.state.value.message!=null}
            assertEquals(snapshot(),c.state.value.snapshot);assertTrue(c.state.value.message!!.contains("报告仍可查看"))
            fail=false;c.refresh();await{!c.state.value.loading};assertNull(c.state.value.message);assertEquals(snapshot(),c.state.value.snapshot)
        }finally{scope.cancel()}
    }
    @Test fun firstLoadFailureDoesNotPretendInventoryIsEmpty()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob());val c=ProfileInventoryController(scope,{throw IOException()},{},{})
        try{c.attach("a");c.refresh();await{!c.state.value.loading};assertNull(c.state.value.snapshot);assertNotNull(c.state.value.message);assertFalse(c.state.value.message!!.contains("上次"))}finally{scope.cancel()}
    }
    @Test fun inventoryFailureCannotPartiallyApplyNewProfile()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob());var reads=0;var updates=0
        val c=ProfileInventoryController(scope,{reads++;val profile=snapshot().profile
            if(reads>1)throw IOException("items unavailable");ProfileInventorySnapshot(profile,emptyList())},{updates++},{})
        try{c.attach("a");c.refresh();await{!c.state.value.loading};c.refresh();await{c.state.value.message!=null}
            assertEquals(1,updates);assertTrue(c.state.value.snapshot!!.items.isEmpty())
        }finally{scope.cancel()}
    }
    @Test fun switchingAccountRejectsLateReadAndClearsPreviousInventory()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob());val gate=CompletableDeferred<ProfileInventorySnapshot>();var updates=0
        val c=ProfileInventoryController(scope,{withContext(NonCancellable){gate.await()}},{updates++},{})
        try{c.attach("a");c.refresh();yield();c.attach("b");gate.complete(snapshot());delay(10)
            assertNull(c.state.value.snapshot);assertFalse(c.state.value.loading);assertEquals(0,updates)
        }finally{scope.cancel()}
    }
    @Test fun newerRefreshCannotBeOverwrittenByPreSettlementResponse()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob());val gate=CompletableDeferred<ProfileInventorySnapshot>();var reads=0
        val c=ProfileInventoryController(scope,{reads++;if(reads==1)withContext(NonCancellable){gate.await()}else snapshot()},{},{})
        try{c.attach("a");c.refresh();yield();c.refresh();await{!c.state.value.loading};gate.complete(snapshot(1));delay(10)
            assertEquals(2,c.state.value.snapshot!!.profile.level)
        }finally{scope.cancel()}
    }
    @Test fun unauthorizedClearsInventoryAndRequestsLogin()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob());var expired=false;var lost=0
        val c=ProfileInventoryController(scope,{if(expired)throw ApiFailure(401);snapshot()},{},{lost++})
        try{c.attach("a");c.refresh();await{!c.state.value.loading};expired=true;c.refresh();await{lost==1};assertNull(c.state.value.snapshot)}finally{scope.cancel()}
    }
    @Test fun wrongOwnerProfileNeverReachesPersonalPage()=runBlocking {
        val scope=CoroutineScope(coroutineContext+SupervisorJob());var updates=0
        val c=ProfileInventoryController(scope,{snapshot().let{it.copy(profile=it.profile.copy(email="other"))}},{updates++},{})
        try{c.attach("a");c.refresh();await{!c.state.value.loading};assertNull(c.state.value.snapshot);assertEquals(0,updates);assertNotNull(c.state.value.message)}finally{scope.cancel()}
    }
    @Test fun ownedItemParserIncludesUnequippedFramesMedalsAndOrigins() {
        val parsed=parseOwnedProfileItems("""{"items":[{"id":"leaf","category":"avatarFrame","name":"新叶","resource":"frame_leaf","equipped":false,"sourceRaidRunIds":["r"]},{"id":"first","category":"medal","name":"第一次打卡","equipped":false,"sourceRaidRunIds":[]}]}""")
        assertEquals(2,parsed.size);assertFalse(parsed.first().equipped);assertEquals(listOf("r"),parsed.first().sourceRaidRunIds)
        assertEquals("第一次打卡",parsed.last().name);assertNull(ownedProfileItemResource(parsed.last().resource))
        assertTrue(parseOwnedProfileItems("""{"items":[]}""").isEmpty())
    }
    @Test fun knownResourcesResolveAndMissingResourcesKeepPlaceholderPath() {
        listOf("frame_leaf","frame_tide","medal_first","medal_streak").forEach{assertNotNull(ownedProfileItemResource(it))}
        assertNull(ownedProfileItemResource("missing"));assertNull(ownedProfileItemResource(""))
    }
}
