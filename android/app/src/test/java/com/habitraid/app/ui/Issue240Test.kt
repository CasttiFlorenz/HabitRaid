package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.IOException
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class Issue240Test {
    private fun entry(id: String) = RaidHistoryEntry(id, "s", "队伍$id", "2026-12-19T08:00:00Z", "Victory", "Completed")
    private suspend fun await(test: () -> Boolean) = withTimeout(3_000) { while (!test()) delay(1) }

    @Test fun paginatesByOpaqueCursorAndDeduplicatesRuns() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob()); val requests = mutableListOf<String?>()
        val c = RaidHistoryController(scope, { cursor -> requests += cursor
            if (cursor == null) RaidHistoryPage(listOf(entry("2")), "opaque")
            else RaidHistoryPage(listOf(entry("2"), entry("1")), null)
        }, { fail("Unauthorized") })
        try {
            c.attach("a"); c.open(); await { c.state.value.loaded }
            c.more(); await { !c.state.value.loading }
            assertEquals(listOf(null, "opaque"), requests)
            assertEquals(listOf("2", "1"), c.state.value.items.map { it.raidRunId })
            c.more(); assertEquals(2, requests.size)
        } finally { scope.cancel() }
    }
    @Test fun failedNextPageRetriesSameCursorAndKeepsExistingRows() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob()); var fail = true
        val requests = mutableListOf<String?>()
        val c = RaidHistoryController(scope, { cursor -> requests += cursor
            if (cursor == null) RaidHistoryPage(listOf(entry("2")), "next")
            else if (fail) throw IOException() else RaidHistoryPage(listOf(entry("1")), null)
        }, {})
        try {
            c.attach("a"); c.open(); await { c.state.value.loaded }; c.more(); await { c.state.value.message != null }
            assertEquals(listOf(entry("2")), c.state.value.items); assertEquals("next", c.state.value.nextCursor)
            fail = false; c.retry(); await { !c.state.value.loading }
            assertEquals(listOf(null, "next", "next"), requests); assertEquals(2, c.state.value.items.size)
        } finally { scope.cancel() }
    }
    @Test fun firstLoadFailureIsNotAnEmptySuccessAndCanRetry() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob()); var fail = true
        val c = RaidHistoryController(scope, { if (fail) throw IOException() else RaidHistoryPage(emptyList(), null) }, {})
        try {
            c.attach("a"); c.open(); await { c.state.value.message != null }; assertFalse(c.state.value.loaded)
            fail = false; c.retry(); await { c.state.value.loaded }; assertNull(c.state.value.message); assertTrue(c.state.value.items.isEmpty())
        } finally { scope.cancel() }
    }
    @Test fun timeoutKeepsHistoryOpenWithPreviousRowsAndRetry() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob()); var timeout = false
        val c = RaidHistoryController(scope, {
            if (timeout) withTimeout(1) { delay(100); RaidHistoryPage(emptyList(), null) }
            else RaidHistoryPage(listOf(entry("1")), null)
        }, {})
        try {
            c.attach("a"); c.open(); await { c.state.value.loaded }
            timeout = true; c.refresh(); await { c.state.value.message != null }
            assertTrue(c.state.value.open); assertEquals(listOf(entry("1")), c.state.value.items)
            timeout = false; c.retry(); await { !c.state.value.loading }; assertNull(c.state.value.message)
        } finally { scope.cancel() }
    }
    @Test fun closingAndReturningKeepsPagesWithoutAnotherRequest() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob()); var reads = 0
        val c = RaidHistoryController(scope, { reads++; RaidHistoryPage(listOf(entry("2"), entry("1")), "more") }, {})
        try {
            c.attach("a"); c.open(); await { c.state.value.loaded }; c.close(); c.open()
            assertEquals(1, reads); assertEquals("more", c.state.value.nextCursor); assertEquals(2, c.state.value.items.size)
        } finally { scope.cancel() }
    }
    @Test fun switchingAccountRejectsEvenUncancellableOldResponses() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob()); val gate = CompletableDeferred<RaidHistoryPage>()
        var old = true
        val c = RaidHistoryController(scope, { if (old) withContext(NonCancellable) { gate.await() } else RaidHistoryPage(emptyList(), null) }, {})
        try {
            c.attach("a"); c.open(); yield(); c.attach("b")
            assertEquals("b", c.state.value.owner); assertFalse(c.state.value.open); assertTrue(c.state.value.items.isEmpty())
            old = false; c.open(); await { c.state.value.loaded }; gate.complete(RaidHistoryPage(listOf(entry("private-a")), null)); delay(10)
            assertTrue(c.state.value.items.isEmpty()); assertEquals("b", c.state.value.owner)
            c.attach(null); assertEquals(RaidHistoryState(), c.state.value)
        } finally { gate.complete(RaidHistoryPage(emptyList(), null)); scope.cancel() }
    }
    @Test fun unauthorizedClearsRecordsBeforeSessionCallback() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob()); var unauthorized = false
        lateinit var c: RaidHistoryController
        c = RaidHistoryController(scope, { throw ApiFailure(401) }, {
            assertTrue(c.state.value.items.isEmpty()); assertFalse(c.state.value.open); unauthorized = true
        })
        try { c.attach("a"); c.open(); await { unauthorized } } finally { scope.cancel() }
    }
    @Test fun concurrentOpenOrMoreDoesNotDuplicateReads() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob()); val gate = CompletableDeferred<RaidHistoryPage>(); var reads = 0
        val c = RaidHistoryController(scope, { reads++; gate.await() }, {})
        try { c.attach("a"); c.open(); yield(); c.open(); c.more(); c.refresh(); assertEquals(1, reads)
            gate.complete(RaidHistoryPage(emptyList(), null)); await { c.state.value.loaded }
        } finally { scope.cancel() }
    }
    @Test fun nonAdvancingCursorBecomesRetryableFailure() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val c = RaidHistoryController(scope, { RaidHistoryPage(listOf(entry("1")), "same") }, {})
        try { c.attach("a"); c.open(); await { c.state.value.loaded }; c.more(); await { c.state.value.message != null }
            assertEquals(1, c.state.value.items.size)
        } finally { scope.cancel() }
    }
    @Test fun reportSelectionSecondThenFirstUsesExactRunAndRespectiveReward() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob()); val reads = mutableListOf<String>()
        val c = RaidReportController(scope, { run -> reads += run
            RaidReport(run, "completed", "Victory", "2026-12-19T08:00:00Z", 0, 20,
                if (run == "2") 2 else 1, 9,
                RaidReportReward(RaidReportExperience(if (run == "2") 20 else 10, null, null, null, null), emptyList(), null))
        }, {})
        try { c.attach("a"); c.open("2"); await { c.state.value.stage == RaidReportStage.Completed }
            assertEquals(2L, c.state.value.report!!.myContribution); assertEquals(20L, c.state.value.report!!.reward!!.experience.amount)
            c.open("1"); assertNull(c.state.value.report); await { c.state.value.stage == RaidReportStage.Completed }
            assertEquals(listOf("2", "1"), reads); assertEquals(1L, c.state.value.report!!.myContribution)
            assertEquals(10L, c.state.value.report!!.reward!!.experience.amount)
        } finally { scope.cancel() }
    }
    @Test fun parsesServerCursorAndKeepsPendingDistinctFromCompleted() {
        val p = parseRaidHistory("""{"items":[{"raidRunId":"r","squadId":"s","squadName":"队伍","endedAtUtc":"2026-12-19T08:00:00Z","outcome":"Victory","phase":"Pending"}],"nextCursor":"opaque"}""")
        assertEquals("r", p.items.single().raidRunId); assertEquals("opaque", p.nextCursor)
        assertEquals("结算处理中", raidHistoryPhase(p.items.single().phase)); assertEquals("已结算", raidHistoryPhase("Completed"))
        assertEquals("结算处理中", raidHistoryPhase("Processing")); assertEquals("结算状态待核实", raidHistoryPhase("Future"))
        assertEquals("结算待重试", raidHistoryPhase("Failed")); assertEquals("结局待确认", raidHistoryOutcome("future"))
        assertEquals("全队倒地", raidHistoryOutcome("Wipe")); assertEquals("时间耗尽", raidHistoryOutcome("Timeout"))
    }
}
