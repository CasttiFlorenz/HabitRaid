package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.IOException
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class Issue214BattleMonitorTest {
    private val target = BattleTarget("squad", "run")
    private fun snapshot(version: Int = 0, run: String = "run") = RaidBattleSnapshot(run, version,
        "active", "2026-12-26T00:00:00Z", null, RaidBattleBoss("Habits守护者", 16-version, 16, 1),
        listOf(RaidBattleMember("me", "本人", true, 16-version, 16, false, false, version.toLong(), 0, 1, null)),
        version.toLong(), 9L, RaidCosts(1,1,1,1), RaidBattleActions(true,true,false,false), null, null, emptyList())
    private class Socket : RaidLiveTransport {
        data class Link(val event: (RaidChanged) -> Unit, val disconnected: () -> Unit, var closed: Boolean = false)
        val links = mutableListOf<Link>()
        var fail = false
        var beforeSubscribe: (() -> Unit)? = null
        val tokens = mutableListOf<String>()
        override suspend fun connect(token: String, runId: String, changed: (RaidChanged) -> Unit, closed: () -> Unit): RaidLiveConnection {
            tokens += token
            if (fail) throw IOException("offline")
            beforeSubscribe?.invoke()
            val link = Link(changed, closed)
            links += link
            return RaidLiveConnection { link.closed = true }
        }
        fun event(version: Int, run: String = "run") = links.last().event(RaidChanged(run, version))
        fun drop() = links.last().disconnected()
    }
    private suspend fun await(test: () -> Boolean) = withTimeout(3_000) { while (!test()) delay(1) }
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Test fun initialSnapshotPrecedesSubscriptionAndSecondQueryClosesGap() = runBlocking {
        val scope = scope(); val socket = Socket(); var version = 0; var reads = 0
        socket.beforeSubscribe = { assertTrue(reads > 0); version = 1 }
        val monitor = RaidBattleMonitor(scope, { reads++; snapshot(version) }, { "token" }, socket, {})
        try {
            monitor.open(target)
            await { monitor.state.value.snapshot?.version == 1 }
            assertEquals(RaidConnectionStatus.Live, monitor.state.value.connection)
            assertTrue(reads >= 2)
        } finally { scope.cancel() }
    }

    @Test fun teammateHintQueriesCompleteSnapshotAndIgnoresOldOrWrongHints() = runBlocking {
        val scope = scope(); val socket = Socket(); var version = 0; var reads = 0
        val monitor = RaidBattleMonitor(scope, { reads++; snapshot(version) }, { "t" }, socket, {})
        try {
            monitor.open(target); await { monitor.state.value.connection == RaidConnectionStatus.Live }
            version = 2; socket.event(2)
            await { monitor.state.value.snapshot?.version == 2 }
            assertEquals(14, monitor.state.value.snapshot?.members?.single()?.currentHp)
            assertEquals(2L, monitor.state.value.snapshot?.teamContribution)
            val before = reads
            socket.event(1); socket.event(2); socket.event(100, "other")
            delay(20)
            assertEquals(before, reads)
        } finally { scope.cancel() }
    }

    @Test fun fallbackPollsAndReconnectionStopsRepeatedPolling() = runBlocking {
        val scope = scope(); val socket = Socket().apply { fail = true }; var version = 0; var reads = 0
        val monitor = RaidBattleMonitor(scope, { reads++; snapshot(version) }, { "t" }, socket, {}, 20, 20)
        try {
            monitor.open(target); await { reads >= 3 }
            version = 3
            await { monitor.state.value.snapshot?.version == 3 }
            socket.fail = false
            await { monitor.state.value.connection == RaidConnectionStatus.Live }
            delay(30); val before = reads; delay(90)
            assertEquals(before, reads)
        } finally { scope.cancel() }
    }

    @Test fun disconnectedSessionRecoversLatestSnapshotAndRefreshesToken() = runBlocking {
        val scope = scope(); val socket = Socket(); var version = 0; var token = "first"
        val monitor = RaidBattleMonitor(scope, { snapshot(version) }, { token }, socket, {}, 20, 20)
        try {
            monitor.open(target); await { monitor.state.value.connection == RaidConnectionStatus.Live }
            socket.fail = true; socket.drop(); version = 4; token = "renewed"
            await { monitor.state.value.snapshot?.version == 4 }
            socket.fail = false
            await { socket.links.size == 2 && monitor.state.value.connection == RaidConnectionStatus.Live }
            assertEquals("renewed", socket.tokens.last())
            assertTrue(socket.links.first().closed)
        } finally { scope.cancel() }
    }

    @Test fun pauseStopsConnectionAndResumeReadsMissedChanges() = runBlocking {
        val scope = scope(); val socket = Socket(); var version = 0; var reads = 0
        val monitor = RaidBattleMonitor(scope, { reads++; snapshot(version) }, { "t" }, socket, {}, 20, 20)
        try {
            monitor.open(target); await { monitor.state.value.connection == RaidConnectionStatus.Live }
            monitor.pause(); val before = reads; version = 5
            socket.event(5); delay(60)
            assertEquals(before, reads)
            assertEquals(RaidConnectionStatus.Paused, monitor.state.value.connection)
            monitor.resume(); await { monitor.state.value.snapshot?.version == 5 }
            assertEquals(2, socket.links.size)
        } finally { scope.cancel() }
    }

    @Test fun oldSceneCallbacksAndLateReadsCannotOverwriteNewScene() = runBlocking {
        val scope = scope(); val socket = Socket(); val gate = CompletableDeferred<RaidBattleSnapshot>()
        var calls = 0
        val monitor = RaidBattleMonitor(scope, { t ->
            if (t.runId == "run" && ++calls > 2) withContext(NonCancellable) { gate.await() }
            else snapshot(if (t.runId == "new") 9 else 0, t.runId)
        }, { "t" }, socket, {})
        try {
            monitor.open(target); await { socket.links.size == 1 }
            val old = socket.links.first(); old.event(RaidChanged("run", 4))
            monitor.open(BattleTarget("other", "new")); await { monitor.state.value.snapshot?.runId == "new" }
            gate.complete(snapshot(99)); old.event(RaidChanged("run", 99)); old.disconnected(); delay(20)
            assertEquals("new", monitor.state.value.snapshot?.runId)
            assertEquals(9, monitor.state.value.snapshot?.version)
            assertTrue(old.closed)
        } finally { gate.complete(snapshot()); scope.cancel() }
    }

    @Test fun closeForAccountChangeClearsDataAndRejectsLateMessages() = runBlocking {
        val scope = scope(); val socket = Socket()
        val monitor = RaidBattleMonitor(scope, { snapshot() }, { "old-account" }, socket, {})
        try {
            monitor.open(target); await { socket.links.isNotEmpty() }
            val old = socket.links.first(); monitor.close()
            old.event(RaidChanged("run", 20)); old.disconnected(); delay(20)
            assertEquals(RaidBattleState(), monitor.state.value)
            assertTrue(old.closed)
        } finally { scope.cancel() }
    }

    @Test fun olderHttpSnapshotNeverRegressesHpOrContribution() = runBlocking {
        val scope = scope(); val socket = Socket(); var version = 5
        val monitor = RaidBattleMonitor(scope, { snapshot(version) }, { "t" }, socket, {})
        try {
            monitor.open(target); await { monitor.state.value.snapshot?.version == 5 }
            version = 2; monitor.refresh(); delay(20)
            assertEquals(5, monitor.state.value.snapshot?.version)
            assertEquals(11, monitor.state.value.snapshot?.boss?.currentHp)
            assertEquals(5L, monitor.state.value.snapshot?.teamContribution)
        } finally { scope.cancel() }
    }

    @Test fun failedHttpRetainsSnapshotThenAutomaticallyRecoversEvenWhenSocketIsLive() = runBlocking {
        val scope = scope(); val socket = Socket(); var failed = false; var version = 0
        val monitor = RaidBattleMonitor(scope, { if (failed) throw IOException(); snapshot(version) }, { "t" }, socket, {}, 20, 20)
        try {
            monitor.open(target); await { monitor.state.value.connection == RaidConnectionStatus.Live }
            failed = true; socket.event(2)
            await { monitor.state.value.message != null }
            assertEquals(0, monitor.state.value.snapshot?.version)
            failed = false; version = 2
            await { monitor.state.value.snapshot?.version == 2 }
            assertNull(monitor.state.value.message)
        } finally { scope.cancel() }
    }

    @Test fun revokedLoginClearsBattleAndStopsReconnect() = runBlocking {
        val scope = scope(); val socket = Socket(); var unauthorized = 0
        val monitor = RaidBattleMonitor(scope, { throw ApiFailure(401) }, { "t" }, socket, { unauthorized++ }, 20, 20)
        try {
            monitor.open(target); await { unauthorized == 1 }; delay(40)
            assertNull(monitor.state.value.snapshot)
            assertEquals(RaidConnectionStatus.Unavailable, monitor.state.value.connection)
            assertTrue(socket.links.isEmpty())
        } finally { scope.cancel() }
    }

    @Test fun parserPreservesFullBattleAndLongBalances() {
        val data = parseRaidBattle("""{"runId":"run","version":7,"phase":"active","endsAt":"2026-12-26T00:00:00Z","endReason":null,
            "boss":{"name":"Habits守护者","currentHp":11,"maxHp":16,"defense":1},
            "members":[{"membershipId":"me","displayName":"本人","isMe":true,"currentHp":12,"maxHp":16,"down":false,
                "canRescue":false,"contribution":5,"shield":4,"rescuesRemaining":1,"rescueBlockedReason":null}],
            "teamContribution":5000000000,"myBalance":6000000000,"costs":{"attack":1,"defense":1,"support":1,"rescue":1,"unit":"action_points"},
            "actions":{"attack":true,"defense":true,"support":false,"rescue":false},"nextMidnight":null,"myRisk":null,
            "recentEvents":[{"kind":"night","at":"2026-12-19T16:00:00Z","version":7,"businessDate":"2026-12-19",
                "team":[{"membershipId":"me","hpBefore":16,"hpAfter":12}]}]}""")
        assertEquals(5_000_000_000L, data.teamContribution)
        assertEquals(6_000_000_000L, data.myBalance)
        assertEquals(12, data.recentEvents.single().team.single().hpAfter)
        assertNull(data.nextMidnight)
        assertNull(data.myRisk)
    }

    @Test fun invalidSnapshotIdentityIsRejectedAndRetried() = runBlocking {
        val scope = scope(); val socket = Socket(); var wrong = true
        val monitor = RaidBattleMonitor(scope, { snapshot(run = if (wrong) "foreign" else "run") }, { "t" }, socket, {}, 20, 20)
        try {
            monitor.open(target); await { monitor.state.value.message != null }
            assertNull(monitor.state.value.snapshot)
            wrong = false
            await { monitor.state.value.snapshot?.runId == "run" }
            assertNull(monitor.state.value.message)
        } finally { scope.cancel() }
    }

    @Test fun hintAheadOfHttpVersionKeepsQueryingUntilCaughtUp() = runBlocking {
        val scope = scope(); val socket = Socket(); var version = 0; var reads = 0
        val monitor = RaidBattleMonitor(scope, { reads++; snapshot(version) }, { "t" }, socket, {}, 20, 20)
        try {
            monitor.open(target); await { monitor.state.value.connection == RaidConnectionStatus.Live }
            val before = reads
            socket.event(3)
            await { reads > before + 1 }
            assertEquals(0, monitor.state.value.snapshot?.version)
            version = 3
            await { monitor.state.value.snapshot?.version == 3 }
            delay(30); val caughtUp = reads; delay(60)
            assertEquals(caughtUp, reads)
        } finally { scope.cancel() }
    }
}
