package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in real JVM/Android data-layer + SignalR test, provisioned by test-raid-recovery.py. */
class Issue214RealInterfaceTest {
    @Test fun teammateActionOfflineRecoveryAndForegroundRefresh() = runBlocking {
        assumeTrue(System.getenv("HABITRAID_RAID_ACCEPTANCE") == "1")
        fun env(key: String) = requireNotNull(System.getenv(key)) { "Missing acceptance environment: $key" }
        val base = env("HABITRAID_RAID_BASE")
        val squad = env("HABITRAID_RAID_SQUAD")
        val run = env("HABITRAID_RAID_RUN")
        val leader = env("HABITRAID_RAID_LEADER")
        val member = env("HABITRAID_RAID_MEMBER")
        val evidence = File(env("HABITRAID_RAID_EVIDENCE"))
        val repository = ServerRepository(base)
        val actual = SignalRRaidTransport(base)
        class Gate : RaidLiveTransport {
            @Volatile var online = true
            var live: RaidLiveConnection? = null
            var disconnected: (() -> Unit)? = null
            override suspend fun connect(token: String, runId: String, changed: (RaidChanged) -> Unit, closed: () -> Unit): RaidLiveConnection {
                if (!online) throw IOException("Simulated observer offline")
                disconnected = closed
                return actual.connect(token, runId, changed, closed).also { live = it }
            }
            fun drop() { online = false; live?.close(); disconnected?.invoke() }
        }
        val gate = Gate()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val reads = AtomicInteger()
        val monitor = RaidBattleMonitor(scope, { target ->
            if (!gate.online) throw IOException("Simulated observer offline")
            reads.incrementAndGet()
            repository.raidBattle(leader, target.squadId, target.runId)
        }, { leader }, gate, { fail("Unexpected authorization loss") }, pollMillis = 100, retryMillis = 100)
        val stages = JSONArray()
        var passed = false
        suspend fun await(test: () -> Boolean) = withTimeout(20_000) { while (!test()) delay(10) }
        fun record(label: String) {
            val state = monitor.state.value
            val data = state.snapshot!!
            stages.put(JSONObject().put("stage", label).put("version", data.version).put("runId", data.runId)
                .put("connection", state.connection.name).put("bossHp", data.boss.currentHp)
                .put("teamContribution", data.teamContribution).put("members", JSONArray(data.members.map {
                    JSONObject().put("membershipId", it.membershipId).put("hp", it.currentHp).put("contribution", it.contribution)
                })))
        }
        suspend fun action(kind: String, version: Int, target: String? = null) = withContext(Dispatchers.IO) {
            val payload = JSONObject().put("requestId", UUID.randomUUID().toString()).put("kind", kind).put("expectedVersion", version)
            if (target != null) payload.put("targetMembershipId", target)
            val request = Request.Builder().url(base + "api/v1/squads/$squad/raid-runs/$run/actions")
                .header("Authorization", "Bearer $member").post(payload.toString().toRequestBody("application/json".toMediaType())).build()
            OkHttpClient().newCall(request).execute().use { response ->
                assertEquals("Teammate action failed", 200, response.code)
                JSONObject(response.body!!.string())
            }
        }
        try {
            monitor.open(BattleTarget(squad, run))
            await { monitor.state.value.connection == RaidConnectionStatus.Live && monitor.state.value.snapshot != null }
            delay(100)
            record("before-teammate-action")
            val initial = monitor.state.value.snapshot!!
            val me = initial.members.single { it.isMe }
            assertEquals(10, me.currentHp)
            val attacker = repository.raidBattle(member, squad, run)
            assertEquals(4, attacker.effects?.inspirationStacks)
            assertEquals(40, attacker.effects?.bonusPercent)
            assertEquals(7, attacker.effects?.attack)
            assertEquals(3, attacker.myRisk?.expectedDamage)
            assertEquals(3, initial.myRisk?.expectedDamage)
            assertEquals(7, action("attack", initial.version).getInt("damage"))
            await { monitor.state.value.snapshot?.version == initial.version + 1 }
            assertEquals(initial.boss.currentHp - 7, monitor.state.value.snapshot!!.boss.currentHp)
            record("automatic-update-after-teammate-attack")
            gate.drop()
            await { monitor.state.value.connection == RaidConnectionStatus.Recovering }
            val beforeOffline = monitor.state.value.snapshot!!
            action("support", beforeOffline.version, me.membershipId)
            delay(250)
            assertEquals(beforeOffline.version, monitor.state.value.snapshot!!.version)
            record("observer-offline-teammate-healed")
            gate.online = true
            await { monitor.state.value.connection == RaidConnectionStatus.Live && monitor.state.value.snapshot?.version == beforeOffline.version + 1 }
            val recovered = monitor.state.value.snapshot!!
            assertTrue(recovered.members.single { it.isMe }.currentHp > me.currentHp)
            assertTrue(recovered.teamContribution > beforeOffline.teamContribution)
            record("reconnected-latest-hp-and-contribution")
            delay(150); val settled = reads.get(); delay(350)
            assertEquals("Live connection must stop fallback polling", settled, reads.get())
            monitor.pause()
            action("attack", recovered.version)
            assertEquals(RaidConnectionStatus.Paused, monitor.state.value.connection)
            monitor.resume()
            await { monitor.state.value.connection == RaidConnectionStatus.Live && monitor.state.value.snapshot?.version == recovered.version + 1 }
            assertEquals(initial.boss.currentHp - 14, monitor.state.value.snapshot!!.boss.currentHp)
            record("foreground-recovered-missed-action")
            passed = true
        } finally {
            monitor.close(); scope.cancel()
            evidence.parentFile?.mkdirs()
            evidence.writeText(JSONObject().put("status", if (passed) "passed" else "failed").put("stages", stages)
                .put("fallbackStoppedAfterReconnect", passed).toString(2))
        }
    }
}
